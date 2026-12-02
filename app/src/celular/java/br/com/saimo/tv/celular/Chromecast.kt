package br.com.saimo.tv.celular

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.mediarouter.app.MediaRouteChooserDialog
import br.com.saimo.tv.R
import br.com.saimo.tv.Transmitir
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.images.WebImage

/**
 * Chromecast no celular: escolhe o aparelho (a lista do próprio Android) e
 * manda o vídeo para o receptor padrão do Google, que toca MP4, HLS e DASH.
 * O controle de volume e o pausar ficam na notificação do sistema.
 *
 * Antes de mandar, o app confere a fonte do jeito que o Chromecast vai pedir
 * (sem os cabeçalhos do app, com Origin): o tipo real (lista de canais tem HLS
 * sem ".m3u8" no nome, que ia como MP4 e falhava calado), se o servidor libera
 * o Chromecast (HLS/DASH precisam de CORS) e se o formato abre lá (MPEG-TS
 * puro e RTMP não abrem). O que não pode ir é avisado com o motivo, e se outra
 * fonte do canal puder, o app oferece. Se a TV ainda assim não abrir, avisa.
 */
internal object Chromecast {

    private var pendente: Transmitir.Pedido? = null

    fun ligar(context: Context) {
        if (Transmitir.acao != null) return
        val cast = runCatching { CastContext.getSharedInstance(context.applicationContext) }.getOrNull() ?: return
        sessaoContexto = context.applicationContext
        cast.sessionManager.addSessionManagerListener(ouvinte, CastSession::class.java)
        Transmitir.acao = { tela, pedido -> transmitir(tela, pedido) }
    }

    private fun transmitir(tela: Activity, pedido: Transmitir.Pedido) {
        val cast = runCatching { CastContext.getSharedInstance(tela.applicationContext) }.getOrNull()
            ?: return Toast.makeText(tela, R.string.celular_cast_indisponivel, Toast.LENGTH_LONG).show()
        Toast.makeText(tela, R.string.celular_cast_testando, Toast.LENGTH_SHORT).show()
        Thread({
            val analise = analisar(pedido.url, pedido.exigeCabecalho)
            // A fonte escolhida não vai: procura entre as outras do canal uma que vá.
            var alternativa: Pair<Int, Analise>? = null
            if (!analise.ok) {
                for ((i, url) in pedido.alternativas.withIndex()) {
                    if (url == pedido.url) continue
                    val a = analisar(url, false)
                    if (a.ok) { alternativa = (i + 1) to a; break }
                }
            }
            tela.runOnUiThread {
                if (tela.isFinishing) return@runOnUiThread
                when {
                    analise.ok -> seguir(tela, cast, pedido.copy(url = analise.url), analise.tipo)
                    alternativa != null -> android.app.AlertDialog.Builder(tela)
                        .setTitle(tela.getString(R.string.celular_cast_nao_da, tela.getString(analise.motivo)))
                        .setMessage(tela.getString(R.string.celular_cast_outra_fonte, alternativa.first))
                        .setPositiveButton(R.string.celular_transmitir) { _, _ ->
                            seguir(tela, cast, pedido.copy(url = alternativa.second.url), alternativa.second.tipo)
                        }
                        .setNegativeButton(R.string.celular_fechar, null)
                        .show()
                    else -> android.app.AlertDialog.Builder(tela)
                        .setMessage(tela.getString(R.string.celular_cast_nao_da, tela.getString(analise.motivo)))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }, "cast-analise").start()
    }

    private fun seguir(tela: Activity, cast: CastContext, pedido: Transmitir.Pedido, tipo: String) {
        tipoPendente = tipo
        val sessao = cast.sessionManager.currentCastSession
        if (sessao != null && sessao.isConnected) { carregar(tela, sessao, pedido, tipo); return }
        pendente = pedido
        val seletor = cast.mergedSelector ?: return
        MediaRouteChooserDialog(tela, androidx.appcompat.R.style.Theme_AppCompat_Dialog).apply {
            routeSelector = seletor
            show()
        }
    }

    /** Resultado da conferência: o endereço final (depois dos redirecionamentos) e o tipo. */
    internal data class Analise(val ok: Boolean, val url: String, val tipo: String = "video/mp4", val motivo: Int = R.string.celular_cast_motivo_fora)

    /**
     * Pede o começo da fonte como o Chromecast pediria: sem os cabeçalhos do app
     * e com Origin (o receptor é uma página da gstatic.com). Roda fora da tela.
     */
    internal fun analisar(url: String, exigeCabecalho: Boolean): Analise {
        val esquema = url.substringBefore(':').lowercase()
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (esquema == "file" || esquema == "content" || host == "127.0.0.1" || host == "localhost")
            return Analise(false, url, motivo = R.string.celular_cast_motivo_local)
        if (esquema !in setOf("http", "https"))
            return Analise(false, url, motivo = R.string.celular_cast_motivo_formato)
        val pedido = runCatching {
            okhttp3.Request.Builder().url(url)
                .header("Origin", "https://www.gstatic.com")
                .header("Range", "bytes=0-4095")
                .build()
        }.getOrNull() ?: return Analise(false, url)
        val cliente = br.com.saimo.tv.Playback.client.newBuilder()
            .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        return runCatching {
            cliente.newCall(pedido).execute().use { r ->
                val final = r.request.url.toString()
                if (!r.isSuccessful) {
                    return@use Analise(false, final, motivo = if (exigeCabecalho || r.code == 403 || r.code == 401)
                        R.string.celular_cast_motivo_cabecalho else R.string.celular_cast_motivo_fora)
                }
                val ct = r.header("Content-Type").orEmpty().lowercase()
                val corpo = runCatching { r.peekBody(512).bytes() }.getOrDefault(ByteArray(0))
                val texto = String(corpo, Charsets.ISO_8859_1)
                val cors = r.header("Access-Control-Allow-Origin") != null
                val tipo = when {
                    texto.startsWith("#EXTM3U") || ct.contains("mpegurl") -> "application/x-mpegURL"
                    texto.contains("<MPD") || ct.contains("dash+xml") -> "application/dash+xml"
                    corpo.isNotEmpty() && corpo[0] == 0x47.toByte() || ct.contains("mp2t") -> "video/mp2t"
                    ct.startsWith("video/") || ct.startsWith("audio/") -> ct.substringBefore(';')
                    else -> "video/mp4"
                }
                when {
                    tipo == "video/mp2t" -> Analise(false, final, tipo, R.string.celular_cast_motivo_formato)
                    (tipo == "application/x-mpegURL" || tipo == "application/dash+xml") && !cors ->
                        Analise(false, final, tipo, R.string.celular_cast_motivo_cors)
                    else -> Analise(true, final, tipo)
                }
            }
        }.getOrElse { Analise(false, url, motivo = if (exigeCabecalho) R.string.celular_cast_motivo_cabecalho else R.string.celular_cast_motivo_fora) }
    }

    private fun carregar(context: Context, sessao: CastSession, pedido: Transmitir.Pedido, tipo: String = tipoPendente) {
        val cliente = sessao.remoteMediaClient ?: return
        val meta = MediaMetadata(if (pedido.aoVivo) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, pedido.titulo)
            pedido.subtitulo?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
            pedido.capa?.takeIf { it.startsWith("http") }?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(pedido.url)
            .setStreamType(if (pedido.aoVivo) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(tipo)
            .setMetadata(meta)
            .build()
        val app = context.applicationContext
        cliente.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true)
            .setCurrentTime(if (pedido.aoVivo) 0 else pedido.posicaoMs).build())
            .setResultCallback { r ->
                if (!r.status.isSuccess) Toast.makeText(app, R.string.celular_cast_falhou, Toast.LENGTH_LONG).show()
            }
        // A TV aceitou o pedido mas o vídeo não abriu (erro no meio do caminho): avisa.
        cliente.registerCallback(object : com.google.android.gms.cast.framework.media.RemoteMediaClient.Callback() {
            override fun onStatusUpdated() {
                val st = cliente.mediaStatus ?: return
                if (st.playerState == com.google.android.gms.cast.MediaStatus.PLAYER_STATE_IDLE &&
                    st.idleReason == com.google.android.gms.cast.MediaStatus.IDLE_REASON_ERROR) {
                    cliente.unregisterCallback(this)
                    Toast.makeText(app, R.string.celular_cast_falhou, Toast.LENGTH_LONG).show()
                } else if (st.playerState == com.google.android.gms.cast.MediaStatus.PLAYER_STATE_PLAYING) {
                    cliente.unregisterCallback(this)
                }
            }
        })
        Toast.makeText(context, context.getString(R.string.celular_cast_enviado, sessao.castDevice?.friendlyName ?: "TV"), Toast.LENGTH_SHORT).show()
    }

    @Volatile private var tipoPendente: String = "video/mp4"

    private val ouvinte = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(sessao: CastSession, id: String) {
            val p = pendente ?: return
            pendente = null
            val c = sessaoContexto ?: return
            runCatching { carregar(c, sessao, p) }
                .onFailure { Log.w("SaimoTV", "cast: não carregou", it) }
        }
        override fun onSessionResumed(sessao: CastSession, wasSuspended: Boolean) {}
        override fun onSessionStarting(sessao: CastSession) {}
        override fun onSessionStartFailed(sessao: CastSession, erro: Int) { pendente = null }
        override fun onSessionEnding(sessao: CastSession) {}
        override fun onSessionEnded(sessao: CastSession, erro: Int) {}
        override fun onSessionResuming(sessao: CastSession, id: String) {}
        override fun onSessionResumeFailed(sessao: CastSession, erro: Int) {}
        override fun onSessionSuspended(sessao: CastSession, motivo: Int) {}
    }

    /** O contexto do app, para o aviso de "enviado" quando a sessão abre. */
    @Volatile var sessaoContexto: Context? = null
}
