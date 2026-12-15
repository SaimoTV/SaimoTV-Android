package br.com.saimo.tv

import android.content.Context

/**
 * Última fonte assistida em cada canal, por perfil: voltar ao canal abre nela.
 * Guarda o endereço, não o número — as fontes mudam de ordem e saem da lista.
 */
object FonteDoCanal {

    private const val ARQUIVO = "fontes-do-canal"

    /** Posição da fonte lembrada em [canal]; 0 se não há ou se ela saiu. */
    fun indice(context: Context, canal: Channel): Int {
        val url = Perfis.prefs(context, ARQUIVO).getString(canal.name, null) ?: return 0
        return canal.sources.indexOfFirst { it.url == url }.coerceAtLeast(0)
    }

    /** Chamado quando a fonte toca de fato ou é escolhida à mão. */
    fun guardar(context: Context, canal: Channel, indice: Int) {
        val url = canal.sources.getOrNull(indice)?.url ?: return
        val prefs = Perfis.prefs(context, ARQUIVO)
        if (prefs.getString(canal.name, null) != url) prefs.edit().putString(canal.name, url).apply()
    }
}
