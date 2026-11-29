package br.com.saimo.tv

import android.app.Activity
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Proporção do vídeo na tela, nos players de canal, filme e série: ajustar (imagem inteira,
 * com faixas), preencher (sem faixas, corta as bordas) ou esticar. A escolha vale para todos
 * os players e fica guardada.
 */
@UnstableApi
object Proporcao {
    private const val CHAVE = "proporcao"

    private class Modo(val resize: Int, val nome: Int, val dica: Int)
    private val modos = listOf(
        Modo(AspectRatioFrameLayout.RESIZE_MODE_FIT, R.string.proporcao_ajustar, R.string.proporcao_ajustar_dica),
        Modo(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, R.string.proporcao_preencher, R.string.proporcao_preencher_dica),
        Modo(AspectRatioFrameLayout.RESIZE_MODE_FILL, R.string.proporcao_esticar, R.string.proporcao_esticar_dica),
    )

    private var indice: Int
        get() = if (Preferencias.estaPronta()) Preferencias.inteiro(CHAVE, 0).coerceIn(0, modos.lastIndex) else 0
        set(v) { Preferencias.definirInteiro(CHAVE, v) }

    fun aplicar(video: PlayerView) { video.resizeMode = modos[indice].resize }

    fun rotulo(a: Activity): String = a.getString(modos[indice].nome)

    /** Abre a escolha; [aoMudar] recebe a vista para reaplicar na hora. */
    fun escolher(a: Activity, video: PlayerView) {
        Painel.mostrar(a, a.getString(R.string.proporcao_titulo), modos.mapIndexed { i, m ->
            Painel.Item(a.getString(m.nome), a.getString(m.dica), marcado = i == indice) { indice = i; aplicar(video) }
        })
    }

    fun item(a: Activity, video: PlayerView): Painel.Item =
        Painel.Item(a.getString(R.string.proporcao_titulo), rotulo(a), icone = R.drawable.ic_aspect_ratio) { escolher(a, video) }
}
