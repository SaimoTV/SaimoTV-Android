package br.com.saimo.tv

import androidx.media3.common.util.UnstableApi
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canais ao vivo de addons Stremio: catálogos cujo tipo não é filme nem série
 * ("tv", "channel", "events", "sport"...). Entram no Ao vivo como uma lista a
 * mais (categoria com o nome do addon) e o vídeo só é pedido ao addon na hora
 * de sintonizar (/stream/<tipo>/<id>.json), porque esses links vencem rápido.
 *
 * Mesma regra do site, das TVs Samsung/LG (Saimo-TV/src/utils/addonCanais.ts),
 * da Roku, do Mac e do Windows.
 */
@UnstableApi
object AddonsCanais {

    const val PREFIXO = "stremio-canal:"
    private val TIPOS_DO_ACERVO = setOf("movie", "series", "anime", "other")
    private const val PAGINAS = 10
    private const val VALIDADE_MS = 20 * 60_000L
    private const val VALIDADE_VIDEO_MS = 90_000L

    private class Guardado(val em: Long, val canais: List<Channel>)

    private val lock = Any()
    private val porAddon = HashMap<String, Guardado>()
    private val resolvidos = HashMap<String, Pair<Long, List<Source>>>()
    @Volatile private var carregando = false
    private val ouvintes = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun ehCanal(url: String?): Boolean = url != null && url.startsWith(PREFIXO)

    fun aoMudar(f: () -> Unit) { ouvintes += f }

    private fun catalogos(a: AddonsStore.AddonInstalado) =
        a.manifesto.catalogs.filter { it.type.lowercase() !in TIPOS_DO_ACERVO && it.aceitaSemFiltros() && it.id.isNotBlank() }

    fun temCanais(a: AddonsStore.AddonInstalado) = catalogos(a).isNotEmpty()

    private fun chave(a: AddonsStore.AddonInstalado) = "${a.id}|${a.transportUrl}"

    /** Os canais já carregados dos addons ligados (sem rede). Dispara a carga se estiver velha. */
    fun canais(): List<Channel> {
        val ativos = AddonsStore.ativos().filter { temCanais(it) }
        if (ativos.isEmpty()) return emptyList()
        val agora = System.currentTimeMillis()
        val saida = ArrayList<Channel>()
        var velho = false
        synchronized(lock) {
            for (a in ativos) {
                val g = porAddon[chave(a)]
                if (g == null || agora - g.em > VALIDADE_MS) velho = true
                if (g != null) saida += g.canais
            }
        }
        if (velho) carregar()
        return saida
    }

    /** Endereços dos canais de um addon, para o filtro do Ao vivo. */
    fun fontesDe(a: AddonsStore.AddonInstalado): Set<String> = synchronized(lock) {
        porAddon[chave(a)]?.canais?.mapNotNullTo(HashSet()) { it.sources.firstOrNull()?.url }.orEmpty()
    }

    /** Busca de novo os catálogos de canais (em segundo plano) e avisa quem mostra a lista. */
    fun carregar(forcar: Boolean = false) {
        if (carregando) return
        carregando = true
        Thread {
            var mudou = false
            try {
                for (a in AddonsStore.ativos().filter { temCanais(it) }) {
                    val k = chave(a)
                    val atual = synchronized(lock) { porAddon[k] }
                    if (!forcar && atual != null && System.currentTimeMillis() - atual.em < VALIDADE_MS) continue
                    val novos = baixar(a)
                    if (novos.isNotEmpty() || atual == null) {
                        synchronized(lock) { porAddon[k] = Guardado(System.currentTimeMillis(), novos.ifEmpty { atual?.canais.orEmpty() }) }
                        mudou = true
                    }
                }
            } finally {
                carregando = false
            }
            if (mudou) ouvintes.forEach { runCatching { it() } }
        }.apply { name = "addons-canais"; isDaemon = true }.start()
    }

    private fun categoria(a: AddonsStore.AddonInstalado, cat: StremioProtocol.Catalogo): String {
        val n = cat.name.ifBlank { cat.id }.trim()
        return if (n.equals(a.nome, ignoreCase = true)) a.nome else "${a.nome} · $n"
    }

    private fun baixar(a: AddonsStore.AddonInstalado): List<Channel> {
        val t = runCatching { StremioProtocol.normalizarUrl(a.transportUrl) }.getOrNull() ?: return emptyList()
        val saida = ArrayList<Channel>()
        val vistos = HashSet<String>()
        for (cat in catalogos(a)) {
            for (p in 0 until PAGINAS) {
                val extra = if (p == 0) emptyMap() else mapOf("skip" to (p * 100).toString())
                val corpo = buscarTexto(t.resourceUrl("catalog", cat.type, cat.id, extra)) ?: break
                val metas = runCatching { JSONObject(corpo).optJSONArray("metas") }.getOrNull() ?: JSONArray()
                var novos = 0
                for (i in 0 until metas.length()) {
                    val m = metas.optJSONObject(i) ?: continue
                    val id = m.optString("id").trim()
                    val linhas = m.optString("name").lines().map { it.trim() }.filter { it.isNotEmpty() }
                    if (id.isEmpty() || linhas.isEmpty()) continue
                    val tipo = m.optString("type").ifBlank { cat.type }
                    val url = PREFIXO + listOf(a.id, tipo, id).joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8") }
                    if (!vistos.add(url)) continue
                    novos++
                    val logo = listOf(m.optString("logo"), m.optString("poster")).firstOrNull { it.startsWith("http") }
                    saida += Channel(
                        name = linhas.first(),
                        logo = logo,
                        sources = listOf(Source(url = url, nome = linhas.drop(1).joinToString(" · ").ifBlank { null })),
                        categoria = categoria(a, cat),
                    )
                }
                if (metas.length() < 50 || novos == 0) break
            }
        }
        return saida
    }

    /** Vídeos já resolvidos há pouco para este canal (sem rede). */
    fun resolvidas(url: String): List<Source>? = synchronized(lock) {
        resolvidos[url]?.takeIf { System.currentTimeMillis() - it.first < VALIDADE_VIDEO_MS }?.second
    }

    private val principal = android.os.Handler(android.os.Looper.getMainLooper())

    /** Resolve em segundo plano e entrega na thread principal (lista vazia: o addon não tem vídeo agora). */
    fun preparar(url: String, pronto: (List<Source>) -> Unit) {
        Thread {
            val r = runCatching { resolver(url) }.getOrDefault(emptyList())
            principal.post { pronto(r) }
        }.apply { name = "addons-canal"; isDaemon = true }.start()
    }

    /** Pede ao addon os vídeos do canal agora. Roda fora da thread principal. */
    fun resolver(url: String): List<Source> {
        resolvidas(url)?.let { return it }
        val partes = url.removePrefix(PREFIXO).split('/').map { java.net.URLDecoder.decode(it, "UTF-8") }
        if (partes.size != 3) return emptyList()
        val (addonId, tipo, metaId) = partes
        val a = AddonsStore.ativos().firstOrNull { it.id == addonId } ?: return emptyList()
        val t = runCatching { StremioProtocol.normalizarUrl(a.transportUrl) }.getOrNull() ?: return emptyList()
        val corpo = buscarTexto(t.resourceUrl("stream", tipo, metaId)) ?: return emptyList()
        val streams = runCatching { JSONObject(corpo).optJSONArray("streams") }.getOrNull() ?: return emptyList()
        val saida = ArrayList<Source>()
        for (i in 0 until streams.length()) {
            val s = streams.optJSONObject(i) ?: continue
            // Só o que toca no app: link direto. Link externo (assinar, abrir no navegador) e torrent ficam fora.
            val u = s.optString("url").trim()
            if (!u.startsWith("http")) continue
            val cab = HashMap<String, String>()
            s.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { h ->
                h.keys().forEach { k -> h.optString(k).takeIf { it.isNotBlank() }?.let { cab[k] = it } }
            }
            val titulo = (s.optString("title").ifBlank { s.optString("name") }).lines().firstOrNull()?.trim()
            saida += destinoFinal(Source(url = u, nome = titulo?.ifBlank { null }, headers = cab))
        }
        synchronized(lock) { resolvidos[url] = System.currentTimeMillis() to saida }
        return saida
    }

    /**
     * Endereço sem ".m3u8" (ex.: ".../proxy/hls/<código>") que redireciona para
     * a playlist: segue o redirecionamento e usa o destino, senão o ExoPlayer
     * tratava como vídeo comum e não abria.
     */
    private fun destinoFinal(s: Source): Source {
        if (s.isHls || s.isDash || Regex("\\.(mp4|mkv|ts|mp3|aac)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(s.url)) return s
        return runCatching {
            val req = Request.Builder().url(s.url).header("User-Agent", Playback.DEFAULT_USER_AGENT)
                .header("Range", "bytes=0-2047").apply { s.headers.forEach { (k, v) -> header(k, v) } }.build()
            Playback.client.newCall(req).execute().use { r ->
                val fim = r.request.url.toString()
                val inicio = r.body.source().let { src -> src.request(16); src.buffer.snapshot(minOf(16L, src.buffer.size).toInt()).utf8() }
                when {
                    fim.contains(".m3u8", ignoreCase = true) -> s.copy(url = fim)
                    inicio.trimStart().startsWith("#EXTM3U") -> s.copy(url = fim, hls = true)
                    else -> s
                }
            }
        }.getOrDefault(s)
    }

    private fun buscarTexto(url: String): String? = runCatching {
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", Playback.DEFAULT_USER_AGENT)
            .build()
        Playback.client.newCall(req).execute().use { r -> if (!r.isSuccessful) null else r.body.string() }
    }.getOrNull()
}
