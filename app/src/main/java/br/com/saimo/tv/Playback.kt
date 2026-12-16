package br.com.saimo.tv

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.MediaSource

/**
 * Turns a catalog source into something ExoPlayer can play.
 *
 * The macOS build needs a local proxy and an embedded ffmpeg because
 * AVFoundation refuses DASH outright and decodes HEVC only inside fMP4. None of
 * that applies here: ExoPlayer speaks DASH with ClearKey and HEVC-in-TS
 * natively, so every channel is played straight from its origin.
 */
/// Quanto tempo um endereço resolvido pelo DoH vale sem perguntar de novo.
private const val DNS_VALIDADE_MS = 5 * 60_000L

@UnstableApi
object Playback {

    /** `/api/stream` só escolhe o destino quando chamado; o player precisa do endereço final. */
    fun ehEnderecoDinamico(url: String): Boolean =
        runCatching { URI(url).path == "/api/stream" }.getOrDefault(false)

    /**
     * Pergunta ao `/api/stream` (com `json=1`) para onde ele mandaria o vídeo.
     * Sem isso o destino HLS chegava como vídeo comum e o ExoPlayer acusava
     * formato não reconhecido. Destino http volta embrulhado no proxy do site,
     * que a Cloudflare tem barrado: o app abre http direto, então desembrulha.
     * Roda fora da thread principal; devolve a própria URL quando não dá e
     * `null` quando o servidor afirma (404) que não há vídeo em lugar nenhum.
     */
    fun resolverDinamica(url: String): String? {
        if (!ehEnderecoDinamico(url)) return url
        val doServidor = runCatching {
            val pedido = okhttp3.Request.Builder()
                .url(url.toHttpUrl().newBuilder().setQueryParameter("json", "1").build())
                .header("User-Agent", DEFAULT_USER_AGENT)
                .build()
            client.newCall(pedido).execute().use { r ->
                if (r.code == 404) return@use null
                if (!r.isSuccessful) return@use url
                val json = org.json.JSONObject(r.body?.string().orEmpty())
                if (json.optBoolean("somenteApp", false)) return@use null
                val destino = json.optString("url")
                if (destino.isBlank()) return@use url
                val embrulhado = runCatching { destino.toHttpUrl() }.getOrNull()
                if (embrulhado != null && embrulhado.encodedPath == "/api/proxy") {
                    embrulhado.queryParameter("url")?.takeIf { it.startsWith("http") } ?: destino
                } else destino
            }
        }.getOrNull()

        if (!doServidor.isNullOrBlank()) {
            return doServidor
        }

        // Fallback: se o relay do Pages falhar ou devolver somenteApp/404,
        // resolve diretamente da conexão residencial na RedeFlix:
        return resolverRedeFlixDireto(url)
    }

    /**
     * Resolve diretamente da RedeFlix pelo IP do próprio aparelho.
     */
    fun resolverRedeFlixDireto(url: String): String? = runCatching {
        val uri = url.toHttpUrl()
        val rawId = uri.queryParameter("id")?.removePrefix("tmdb:") ?: return null
        val cleanId = rawId.split(":").firstOrNull() ?: rawId
        if (cleanId.isBlank() || !cleanId.all { it.isDigit() }) return null

        val tipo = uri.queryParameter("tipo") ?: uri.queryParameter("type") ?: "movie"
        val isSerie = tipo.equals("series", ignoreCase = true) || tipo.equals("tv", ignoreCase = true)
        val s = uri.queryParameter("s") ?: uri.queryParameter("temporada") ?: "1"
        val e = uri.queryParameter("e") ?: uri.queryParameter("episodio") ?: "1"
        val versao = uri.queryParameter("versao") ?: uri.queryParameter("v") ?: "dub"

        val pageUrl = if (isSerie) {
            "https://redeflixapi.click/serie/$cleanId/$s/$e"
        } else {
            "https://redeflixapi.click/filme/$cleanId"
        }

        val pageReq = okhttp3.Request.Builder()
            .url(pageUrl)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        val html = client.newCall(pageReq).execute().use { r ->
            if (r.isSuccessful) r.body?.string().orEmpty() else ""
        }
        if (html.isBlank()) return null

        var launchTicket = ""
        val fastMatch = Regex("""fastLaunchTickets\s*=\s*(\{.*?\});""").find(html)
        if (fastMatch != null) {
            val jsonStr = fastMatch.groupValues[1]
            val obj = org.json.JSONObject(jsonStr)
            launchTicket = if (versao.equals("leg", ignoreCase = true)) {
                obj.optString("legendado")
            } else {
                obj.optString("default").takeIf { it.isNotBlank() } ?: obj.optString("legendado")
            }
        }

        if (launchTicket.isBlank() && !versao.equals("leg", ignoreCase = true)) {
            val ticketMatch = Regex("""playbackResolveTicket\s*=\s*"([^"]+)"""").find(html)
            if (ticketMatch != null) {
                launchTicket = ticketMatch.groupValues[1]
            }
        }

        if (launchTicket.isBlank()) return null

        val sourceReq = okhttp3.Request.Builder()
            .url("https://redeflixapi.click/playerkys/source.php")
            .header("Content-Type", "application/json")
            .header("X-Requested-With", "RedeFlixPlayer")
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Referer", "https://redeflixapi.click/playerkys/index.html")
            .header("Origin", "https://redeflixapi.click")
            .post("""{"ticket":"$launchTicket"}""".toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(sourceReq).execute().use { r ->
            if (!r.isSuccessful) return null
            val obj = org.json.JSONObject(r.body?.string().orEmpty())
            obj.optString("url").takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    /**
     * One OkHttp client for everything, resolving names over DNS-over-HTTPS.
     *
     * Some networks filter the resolver and the signed hosts simply do not
     * resolve — that is what forced a DoH fallback into the macOS build. OkHttp
     * ships DoH, so here it is a few lines instead of a hand-written resolver.
     */
    internal val client: OkHttpClient by lazy {
        // As raízes embutidas valem para o próprio DoH também: o certificado do
        // 1.1.1.1 é de uma autoridade que Android antigo não conhece.
        val bootstrap = OkHttpClient.Builder()
            .sslSocketFactory(Confianca.fabrica, Confianca.gerente)
            .build()
        val doh = DnsOverHttps.Builder()
            .client(bootstrap)
            .url("https://1.1.1.1/dns-query".toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("1.1.1.1"),
                InetAddress.getByName("1.0.0.1"))
            .includeIPv6(false)
            .build()
        OkHttpClient.Builder()
            .sslSocketFactory(Confianca.fabrica, Confianca.gerente)
            .dns(NomeValido.dns(Resolvedor(doh)))
            .addInterceptor(NomeValido.interceptor)
            // Listas cifradas do endereço escolhido (ver Cofre).
            .addInterceptor(Cofre.interceptor)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    /**
     * DNS-over-HTTPS primeiro, o resolvedor do sistema quando ele falha.
     *
     * Só DoH era tudo ou nada: bastava o 1.1.1.1 não responder — rede que
     * bloqueia, certificado que o aparelho não aceita — para nenhum nome
     * resolver e todos os canais caírem em "indisponível", mesmo com a
     * internet funcionando para o resto. Depois de algumas vezes em que o
     * sistema achou o que o DoH não achou, o DoH sai de cena até o app fechar,
     * para não pagar a espera dele a cada troca de canal.
     */
    private class Resolvedor(private val doh: okhttp3.Dns) : okhttp3.Dns {
        @Volatile private var derrotas = 0

        /// Respostas do DoH guardadas por 5 minutos. Sem isso, cada troca de
        /// canal ou de fonte num host já visto pagava de novo a ida e volta
        /// ao 1.1.1.1 — de 30 a 300 ms antes do primeiro byte do vídeo.
        private val guardados = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

        override fun lookup(hostname: String): List<InetAddress> {
            if (derrotas >= 3) return okhttp3.Dns.SYSTEM.lookup(hostname)
            val agora = android.os.SystemClock.elapsedRealtime()
            guardados[hostname]?.let { (quando, enderecos) -> if (agora - quando < DNS_VALIDADE_MS) return enderecos }
            return try {
                doh.lookup(hostname).also {
                    derrotas = 0
                    if (guardados.size > 256) guardados.clear()
                    guardados[hostname] = agora to it
                }
            } catch (falha: java.net.UnknownHostException) {
                val doSistema = runCatching { okhttp3.Dns.SYSTEM.lookup(hostname) }.getOrNull()
                    ?: throw falha
                derrotas++
                doSistema
            }
        }
    }

    /**
     * Faz caber um host que o Java recusa.
     *
     * Alguns links vêm num host cujo primeiro rótulo é só underscore (63
     * deles). Underscore não é nome de domínio válido: o `SNIHostName` recusa
     * antes de qualquer byte sair — "Invalid input to toASCII" — e o canal
     * nunca abre, embora o CDN responda normalmente a quem consegue falar com
     * ele.
     *
     * O pedido sai então para o domínio de verdade, que é o que sobra depois de
     * tirar os rótulos inválidos, com o nome inteiro no cabeçalho `Host` — é
     * por ele que o CDN roteia. E como o domínio encurtado não tem endereço
     * próprio no DNS, a busca continua sendo feita pelo nome original.
     */
    private object NomeValido {

        /// Encurtado -> original, preenchido pelo interceptor antes de o DNS
        /// ser consultado para aquela chamada.
        private val nomes = java.util.concurrent.ConcurrentHashMap<String, String>()

        /// O que sobra tirando os rótulos que o DNS não aceita. Nulo quando o
        /// host já é válido, que é o caso de todos os outros.
        private fun encurtar(host: String): String? {
            val partes = host.split(".")
            if (partes.none { rotulo -> rotulo.any { it == '_' } }) return null
            val bons = partes.filterNot { rotulo -> rotulo.any { it == '_' } }
            return if (bons.size >= 2) bons.joinToString(".") else null
        }

        val interceptor = okhttp3.Interceptor { chain ->
            val pedido = chain.request()
            val host = pedido.url.host
            val curto = encurtar(host) ?: return@Interceptor chain.proceed(pedido)
            nomes[curto] = host
            val resposta = chain.proceed(
                pedido.newBuilder()
                    .url(pedido.url.newBuilder().host(curto).build())
                    // Sem isto o CDN devolve 404: o roteamento é pelo nome
                    // completo, não pelo domínio.
                    .header("Host", host)
                    .build())
            // response.request() devolvendo a URL já encurtada é o que
            // quebrava a playlist ao vivo: o HLS recarrega usando a última
            // URL que viu, e "null-null.shop" sozinho não tem "_" nenhum —
            // o encurtamento não roda de novo, o Host some, e a segunda
            // requisição (poucos segundos depois) leva 404 mesmo o link
            // continuando válido. Devolvendo o pedido original aqui, quem
            // recarrega sempre vê o host completo e passa pelo mesmo caminho.
            resposta.newBuilder().request(pedido).build()
        }

        fun dns(base: okhttp3.Dns) = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                base.lookup(nomes[hostname] ?: hostname)
        }
    }

    fun mediaSource(context: Context, source: Source, arquivo: Boolean = false): MediaSource {
        // Arquivo no aparelho (download do celular): direto do disco.
        if (source.url.startsWith("file:") || source.url.startsWith("content:")) {
            return ProgressiveMediaSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context))
                .createMediaSource(MediaItem.fromUri(source.url))
        }
        val cabecalhos = linkedMapOf<String, String>()
        // Todo navegador e todo player manda `Accept`; o OkHttp não manda
        // nenhum, e há servidor que trata a ausência como cliente suspeito.
        // Há servidor que responde 200 com "security error" no lugar da
        // playlist quando falta o cabeçalho, e a fonte cai.
        cabecalhos["Accept"] = "*/*"
        var userAgentEfetivo = source.userAgent
        for ((chave, valor) in source.headers) {
            if (chave.equals("User-Agent", ignoreCase = true)) {
                if (userAgentEfetivo.isNullOrBlank()) userAgentEfetivo = valor
            } else if (chave.isNotBlank() && valor.isNotBlank()) {
                cabecalhos[chave] = valor
            }
        }
        source.referer?.let { cabecalhos["Referer"] = it }
        val upstream: DataSource.Factory = OkHttpDataSource.Factory(client)
            .setUserAgent(userAgentEfetivo ?: DEFAULT_USER_AGENT)
            .apply {
                // Some CDNs only serve the manifest when a matching Referer/headers are sent.
                if (cabecalhos.isNotEmpty()) setDefaultRequestProperties(cabecalhos)
            }
        val http: DataSource.Factory = ResolvingDataSource.Factory(upstream) { dataSpec ->
            val original = dataSpec.uri.toString()
            val resolved = corrigirCaminhoDaPlaylist(source.url, original)
            if (resolved == original) dataSpec else dataSpec.withUri(Uri.parse(resolved))
        }

        val itemBuilder = MediaItem.Builder().setUri(source.url)
        val zeroModo = Preferencias.zeroDelay
        if (zeroModo != "off") {
            val liveConfig = when (zeroModo) {
                "agressivo" -> MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(2500)
                    .setMinOffsetMs(1500)
                    .setMaxOffsetMs(6000)
                    .setMaxPlaybackSpeed(1.08f)
                    .setMinPlaybackSpeed(1.0f)
                    .build()
                else -> MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(5000)
                    .setMinOffsetMs(3000)
                    .setMaxOffsetMs(12000)
                    .setMaxPlaybackSpeed(1.04f)
                    .setMinPlaybackSpeed(1.0f)
                    .build()
            }
            itemBuilder.setLiveConfiguration(liveConfig)
        }
        val item = itemBuilder.build()
        return when {
            source.isDash -> DashMediaSource.Factory(http)
                .setDrmSessionManagerProvider { clearKeyManager(source) }
                .createMediaSource(item)
            source.isHls ->
                HlsMediaSource.Factory(http)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(item)
            // Fluxo MPEG-TS cru, servido direto e não por playlist. Metade das
            // listas de IPTV é assim, muitas vezes sem extensão nenhuma na URL.
            // Mandá-lo para o HLS é pedir uma playlist a quem só tem vídeo: o
            // canal não abria no TV Box e abria no Mac, que passa pelo ffmpeg.
            // Só filme/série ([arquivo]): canal ao vivo não se retoma por posição.
            else -> ProgressiveMediaSource.Factory(if (arquivo) RetomaDataSource.Factory(http) else http)
                .createMediaSource(item)
        }
    }

    /**
     * Corrige segmentos relativos de proxies cuja playlist aponta para outra pasta.
     *
     * Exemplo real: a playlist chega em `/tos-.../proxy.m3u8`, mas o parâmetro
     * `url=https://origem/docs/amc/__index.m3u8` informa que os segmentos vivem
     * em `/docs/amc/`. O ExoPlayer segue a regra HLS e tenta o segmento ao lado
     * da URL externa; esse CDN, porém, exige a pasta indicada pelo `url=`. O Mac
     * já faz a mesma correção no proxy local.
     *
     * Só pedidos relativos ao diretório da playlist são alterados. A própria
     * playlist, URLs absolutas de outros hosts e fontes comuns ficam intactas.
     */
    internal fun corrigirCaminhoDaPlaylist(origem: String, pedido: String): String {
        val manifest = runCatching { URI.create(origem) }.getOrNull() ?: return pedido
        val request = runCatching { URI.create(pedido) }.getOrNull() ?: return pedido
        val manifestPath = manifest.rawPath ?: return pedido
        val requestPath = request.rawPath ?: return pedido

        // A playlist ao vivo é recarregada periodicamente e deve conservar sua
        // query assinada. Só filhos relativos dela precisam da base alternativa.
        if (requestPath == manifestPath) return pedido
        if (manifest.scheme != request.scheme || manifest.rawAuthority != request.rawAuthority) {
            return pedido
        }

        val nestedValue = manifest.rawQuery
            ?.split('&')
            ?.firstOrNull { it.startsWith("url=") }
            ?.substringAfter("url=")
            ?: return pedido
        val nested = runCatching {
            URI.create(URLDecoder.decode(nestedValue, StandardCharsets.UTF_8.name()))
        }.getOrNull() ?: return pedido
        val nestedPath = nested.rawPath ?: return pedido

        val manifestDir = manifestPath.substringBeforeLast('/', "") + "/"
        val nestedDir = nestedPath.substringBeforeLast('/', "") + "/"
        if (!requestPath.startsWith(manifestDir)) return pedido

        val correctedPath = nestedDir + requestPath.removePrefix(manifestDir)
        return buildString {
            append(request.scheme)
            append("://")
            append(request.rawAuthority)
            append(correctedPath)
            request.rawQuery?.let { append('?').append(it) }
            request.rawFragment?.let { append('#').append(it) }
        }
    }

    /**
     * ClearKey licences are handed over locally — the key already lives in the
     * catalog, so there is no licence server to call.
     */
    private fun clearKeyManager(source: Source): DefaultDrmSessionManager {
        val keyId = source.keyId
        val key = source.key
        val callback = if (keyId != null && key != null) {
            LocalMediaDrmCallback(clearKeyJson(keyId, key).toByteArray())
        } else {
            LocalMediaDrmCallback(ByteArray(0))
        }
        return DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
            .setMultiSession(false)
            .build(callback)
    }

    /** The W3C ClearKey format wants base64url of the raw bytes, not the hex. */
    private fun clearKeyJson(keyIdHex: String, keyHex: String): String {
        val kid = base64Url(keyIdHex)
        val k = base64Url(keyHex)
        return """{"keys":[{"kty":"oct","kid":"$kid","k":"$k"}],"type":"temporary"}"""
    }

    private fun base64Url(hex: String): String {
        val clean = hex.replace("-", "").trim()
        val bytes = ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return Base64.encodeToString(bytes, Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
    }

    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/18.0 Safari/605.1.15"
}
