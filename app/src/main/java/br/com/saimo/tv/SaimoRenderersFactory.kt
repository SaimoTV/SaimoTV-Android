package br.com.saimo.tv

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * Fábrica de renderizadores do Saimo TV:
 * - Ativa fallback automático de decodificadores de hardware para software se a fonte falhar.
 * - Acopla o [NormalizadorAudioProcessor] diretamente ao AudioSink para nivelar o volume
 *   de canais baixos (ex: Cartoon) e altos (ex: Warner) em tempo real.
 * - Vídeo HDR (HDR10/HLG, comum no 4K) numa tela que não é HDR, e sempre no celular: pede ao decodificador para
 *   converter para SDR (Android 13+). Sem isso o celular mostra a imagem escura e lavada.
 */
@UnstableApi
class SaimoRenderersFactory(context: Context) : DefaultRenderersFactory(context) {

    init {
        setEnableDecoderFallback(true)
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink? {
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(NormalizadorAudioProcessor()))
            .build()
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>
    ) {
        val antes = out.size
        super.buildVideoRenderers(
            context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, out
        )
        // Celular: sempre SDR (tela HDR de celular escurecia e mudava de cor). TV Box: só em tela comum.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (!CorDoVideo.soSdr && telaHdr(context)) return
        val i = (antes until out.size).firstOrNull { out[it] is MediaCodecVideoRenderer } ?: return
        out[i] = VideoHdrParaSdr(
            context, mediaCodecSelector, allowedVideoJoiningTimeMs, enableDecoderFallback,
            eventHandler, eventListener
        )
    }

    private fun telaHdr(context: Context): Boolean = runCatching {
        val d = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .getDisplay(Display.DEFAULT_DISPLAY)
        d?.isHdr == true
    }.getOrDefault(false)

    private class VideoHdrParaSdr(
        context: Context,
        selector: MediaCodecSelector,
        joiningMs: Long,
        fallback: Boolean,
        handler: Handler,
        listener: VideoRendererEventListener
    ) : MediaCodecVideoRenderer(context, selector, joiningMs, fallback, handler, listener, MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY) {
        override fun getMediaFormat(
            format: Format,
            codecMimeType: String,
            codecMaxValues: CodecMaxValues,
            codecOperatingRate: Float,
            deviceNeedsNoPostProcessWorkaround: Boolean,
            tunnelingAudioSessionId: Int
        ): MediaFormat {
            val mf = super.getMediaFormat(
                format, codecMimeType, codecMaxValues, codecOperatingRate,
                deviceNeedsNoPostProcessWorkaround, tunnelingAudioSessionId
            )
            val transferencia = format.colorInfo?.colorTransfer
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (transferencia == C.COLOR_TRANSFER_ST2084 || transferencia == C.COLOR_TRANSFER_HLG)
            ) {
                // Só um pedido: o decodificador que não sabe converter ignora e segue em HDR.
                mf.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            return mf
        }
    }
}
