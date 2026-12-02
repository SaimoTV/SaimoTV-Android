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
        /** A fonte só abre com cabeçalho (referer, user-agent...) que o Chromecast não manda. */
        val exigeCabecalho: Boolean = false,
        /** Outras fontes do mesmo canal/título: se esta não puder ir, o app oferece uma que possa. */
        val alternativas: List<String> = emptyList(),
    )

    @Volatile var acao: ((Activity, Pedido) -> Unit)? = null

    val disponivel: Boolean get() = acao != null
}
