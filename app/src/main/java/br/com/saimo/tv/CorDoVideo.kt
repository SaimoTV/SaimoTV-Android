package br.com.saimo.tv

import android.content.pm.ActivityInfo
import android.os.Build
import android.view.Window

/**
 * Cor do vídeo HDR (4K costuma vir em HDR10/HLG).
 *
 * TV Box: em tela HDR a janela entra em modo HDR; senão a TV mostra o HDR achatado.
 *
 * Celular: sempre SDR. Celular de tela HDR ligava o modo HDR da janela e o sistema
 * baixava o brilho do resto da tela e mexia nas cores cada vez que o vídeo trocava
 * de faixa (a tela "escurecia às vezes"). Agora o decodificador converte para SDR
 * ([SaimoRenderersFactory]) e, no Android 15+, a janela pede zero de folga HDR: se
 * algum decodificador ignorar a conversão, o próprio sistema converte a imagem.
 */
object CorDoVideo {
    val soSdr: Boolean get() = BuildConfig.FLAVOR == "celular"

    /** Chamar ao abrir o player: o celular já começa travado em SDR. */
    fun preparar(janela: Window) {
        if (!soSdr) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && janela.colorMode != ActivityInfo.COLOR_MODE_DEFAULT) {
            janela.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            runCatching { janela.setDesiredHdrHeadroom(1f) }
        }
    }

    /** A cada troca de faixa: modo HDR só no TV Box com tela HDR. */
    fun aplicar(janela: Window, videoHdr: Boolean, telaHdr: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (soSdr) {
            preparar(janela)
            return
        }
        val modo = if (videoHdr && telaHdr) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        if (janela.colorMode != modo) janela.colorMode = modo
    }
}
