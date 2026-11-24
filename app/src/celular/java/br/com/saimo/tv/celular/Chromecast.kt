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
 * Fonte que exige cabeçalho (referer) não abre no Chromecast: o receptor
 * padrão não tem como mandá-lo.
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
        val sessao = cast.sessionManager.currentCastSession
        if (sessao != null && sessao.isConnected) { carregar(tela, sessao, pedido); return }
        pendente = pedido
        val seletor = cast.mergedSelector ?: return
        MediaRouteChooserDialog(tela, androidx.appcompat.R.style.Theme_AppCompat_Dialog).apply {
            routeSelector = seletor
            show()
        }
    }

    private fun carregar(context: Context, sessao: CastSession, pedido: Transmitir.Pedido) {
        val cliente = sessao.remoteMediaClient ?: return
        val meta = MediaMetadata(if (pedido.aoVivo) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, pedido.titulo)
            pedido.subtitulo?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
            pedido.capa?.takeIf { it.startsWith("http") }?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val tipo = when {
            pedido.url.substringBefore('?').endsWith(".m3u8", true) || pedido.url.contains(".m3u8?", true) -> "application/x-mpegURL"
            pedido.url.substringBefore('?').endsWith(".mpd", true) -> "application/dash+xml"
            else -> "video/mp4"
        }
        val info = MediaInfo.Builder(pedido.url)
            .setStreamType(if (pedido.aoVivo) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(tipo)
            .setMetadata(meta)
            .build()
        cliente.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true)
            .setCurrentTime(if (pedido.aoVivo) 0 else pedido.posicaoMs).build())
        Toast.makeText(context, context.getString(R.string.celular_cast_enviado, sessao.castDevice?.friendlyName ?: "TV"), Toast.LENGTH_SHORT).show()
    }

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
