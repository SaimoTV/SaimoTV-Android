package br.com.saimo.tv

import android.app.Activity

/**
 * Mandar o que está tocando para outra tela (Chromecast). Só o app de celular
 * preenche [acao]; no TV Box fica nula e o botão nem aparece.
 */
object Transmitir {
    data class Pedido(
        val url: String,
        val titulo: String,
        val subtitulo: String? = null,
        val capa: String? = null,
        val posicaoMs: Long = 0,
        val aoVivo: Boolean = false,
    )

    @Volatile var acao: ((Activity, Pedido) -> Unit)? = null

    val disponivel: Boolean get() = acao != null
}
