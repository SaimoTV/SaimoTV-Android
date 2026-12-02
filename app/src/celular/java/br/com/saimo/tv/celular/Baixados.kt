package br.com.saimo.tv.celular

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.Alvo
import br.com.saimo.tv.Playback
import br.com.saimo.tv.Titulos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Filmes e episódios baixados para ver sem internet.
 *
 * Desde a 3.5.5 quem baixa é o [BaixadorRapido] (várias conexões ao mesmo
 * tempo, retomada depois de fechar o app); os downloads antigos, feitos pelo
 * gerenciador do Android (id >= 0), continuam aparecendo. Os arquivos ficam na
 * pasta do app (Android/data/com.saimo.tv/files/Movies), sem pedir permissão;
 * desinstalar o app apaga junto.
 *
 * Como no app antigo, só arquivo direto (MP4, MKV...): fonte HLS não tem um
 * arquivo só para baixar.
 */
@UnstableApi
internal object Baixados {

    private const val PREFS = "celular_baixados"
    private const val LISTA = "lista"
    /** Item baixado pelo [BaixadorRapido] (os do gerenciador do Android têm id >= 0). */
    const val ID_SAIMO = -1L

    data class Item(
        val alvo: Alvo,
        val temporada: Int,
        val episodio: Int,
        val capa: String,
        val idDoDownload: Long,
        val arquivo: String,
        val em: Long,
    ) {
        val chave: String get() = chave(alvo, temporada, episodio)
        val rotulo: String get() = if (temporada > 0) "${alvo.titulo} · T$temporada E$episodio" else alvo.nomeCompleto
    }

    data class Estado(val baixados: Long, val total: Long, val situacao: Int) {
        val pronto: Boolean get() = situacao == DownloadManager.STATUS_SUCCESSFUL
        val falhou: Boolean get() = situacao == DownloadManager.STATUS_FAILED
        val fracao: Float get() = if (total > 0) (baixados.toFloat() / total).coerceIn(0f, 1f) else 0f
    }

    fun chave(alvo: Alvo, temporada: Int, episodio: Int) = "${if (alvo.serie) "s" else "f"}|${alvo.titulo}|${alvo.ano}|$temporada|$episodio"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun gerenciador(c: Context) = c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun todos(c: Context): List<Item> = runCatching {
        val arr = JSONArray(prefs(c).getString(LISTA, "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Item(Alvo(o.getString("titulo"), o.optBoolean("serie"), o.optString("letra"), o.optString("ano"), o.optString("colecao"), o.optInt("tmdb")),
                o.optInt("temporada"), o.optInt("episodio"), o.optString("capa"), o.optLong("id"), o.optString("arquivo"), o.optLong("em"))
        }
    }.getOrDefault(emptyList())

    private fun gravar(c: Context, itens: List<Item>) {
        val arr = JSONArray()
        itens.forEach { i ->
            arr.put(JSONObject().put("titulo", i.alvo.titulo).put("serie", i.alvo.serie).put("letra", i.alvo.letra)
                .put("ano", i.alvo.ano).put("colecao", i.alvo.colecao).put("tmdb", i.alvo.tmdbId)
                .put("temporada", i.temporada).put("episodio", i.episodio).put("capa", i.capa)
                .put("id", i.idDoDownload).put("arquivo", i.arquivo).put("em", i.em))
        }
        prefs(c).edit().putString(LISTA, arr.toString()).apply()
    }

    fun de(c: Context, alvo: Alvo, temporada: Int = 0, episodio: Int = 0): Item? =
        todos(c).firstOrNull { it.chave == chave(alvo, temporada, episodio) }

    fun estado(c: Context, item: Item): Estado? = if (item.idDoDownload < 0) BaixadorRapido.estado(item.chave, File(item.arquivo)) else runCatching {
        gerenciador(c).query(DownloadManager.Query().setFilterById(item.idDoDownload)).use { cur ->
            if (!cur.moveToFirst()) return@use null
            Estado(
                cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
            )
        }
    }.getOrNull()

    /** O arquivo pronto para tocar, ou nulo enquanto baixa (ou se sumiu). */
    fun arquivoPronto(c: Context, item: Item): String? {
        val f = File(item.arquivo)
        if (!f.exists() || f.length() == 0L) return null
        return if (estado(c, item)?.pronto != false) Uri.fromFile(f).toString() else null
    }

    /** O primeiro endereço que é um arquivo só (não HLS nem DASH), já resolvido. */
    suspend fun enderecoBaixavel(fontes: Map<String, List<String>>): String? = withContext(Dispatchers.IO) {
        val todos = (fontes["dub"].orEmpty() + fontes["leg"].orEmpty() + fontes.values.flatten()).distinct()
        for (url in todos) {
            val real = if (Playback.ehEnderecoDinamico(url)) Playback.resolverDinamica(url) ?: continue else url
            val caminho = real.substringBefore('?').lowercase()
            if (caminho.endsWith(".m3u8") || caminho.endsWith(".mpd") || caminho.endsWith(".txt")) continue
            return@withContext real
        }
        null
    }

    /** Uma fonte que pode virar arquivo: a versão (dub/leg) e o endereço de origem. */
    data class Opcao(val versao: String, val url: String)

    /** Todas as fontes candidatas a download (sem resolver endereços dinâmicos, que só se resolvem ao baixar). */
    fun opcoes(fontes: Map<String, List<String>>): List<Opcao> {
        val ordem = fontes.keys.sortedBy { if (it == "dub") 0 else if (it == "leg") 1 else 2 }
        val out = mutableListOf<Opcao>()
        for (v in ordem) for (url in fontes[v].orEmpty().distinct()) {
            if (!Playback.ehEnderecoDinamico(url)) {
                val caminho = url.substringBefore('?').lowercase()
                if (caminho.endsWith(".m3u8") || caminho.endsWith(".mpd") || caminho.endsWith(".txt")) continue
            }
            if (out.none { it.url == url }) out += Opcao(v, url)
        }
        return out
    }

    /** Começa a baixar. Devolve falso quando não há arquivo baixável. [escolhida] é a fonte que o usuário escolheu. */
    suspend fun baixar(c: Context, r: Titulos.Resolvido, ep: Titulos.Ep?, capa: String, escolhida: Opcao? = null): Boolean {
        val fontes = ep?.fontes ?: r.filme?.fontes ?: return false
        val url = if (escolhida != null) withContext(Dispatchers.IO) {
            if (Playback.ehEnderecoDinamico(escolhida.url)) Playback.resolverDinamica(escolhida.url) else escolhida.url
        } ?: return false else enderecoBaixavel(fontes) ?: return false
        val temporada = ep?.temporada ?: 0
        val numero = ep?.numero ?: 0
        de(c, r.alvo, temporada, numero)?.let { remover(c, it) }
        val pasta = c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: return false
        val extensao = url.substringBefore('?').substringAfterLast('.', "mp4").take(4).lowercase().filter { it.isLetterOrDigit() }.ifBlank { "mp4" }
        val nome = (r.alvo.titulo + if (temporada > 0) " T${temporada}E$numero" else "")
            .replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(80) + ".$extensao"
        val arquivo = File(pasta, nome)
        val item = Item(r.alvo, temporada, numero, capa, ID_SAIMO, arquivo.path, System.currentTimeMillis())
        gravar(c, todos(c).filterNot { it.chave == item.chave } + item)
        BaixadorRapido.iniciar(c, item.chave, url, arquivo, item.rotulo)
        return true
    }

    /** Downloads parados no meio (app fechado, rede caiu) continuam. */
    fun retomar(c: Context) = BaixadorRapido.retomar(c, todos(c).filter { it.idDoDownload < 0 })

    fun remover(c: Context, item: Item) {
        if (item.idDoDownload < 0) BaixadorRapido.cancelar(item.chave)
        else runCatching { gerenciador(c).remove(item.idDoDownload) }
        runCatching { File(item.arquivo).delete() }
        runCatching { File(item.arquivo + ".saimo").delete() }
        gravar(c, todos(c).filterNot { it.chave == item.chave })
    }
}
