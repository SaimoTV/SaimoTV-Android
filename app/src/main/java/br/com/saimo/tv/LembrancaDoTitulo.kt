package br.com.saimo.tv

import android.content.Context

/**
 * O que a pessoa escolheu num título, para voltar igual ao reabrir:
 * a versão (dublado/legendado), a origem da fonte (o add-on) e o id que o
 * add-on usa (kitsu:…, tt…). Sem isto, o "continuar de onde parou" de um
 * anime visto legendado por add-on voltava dublado, e sem a fonte do add-on
 * (o id dele se perdia e a busca nos add-ons não achava nada).
 *
 * Por perfil, arquivo "titulo_lembranca"; chave "s|título" ou "f|título".
 */
object LembrancaDoTitulo {
    private const val ARQUIVO = "titulo_lembranca"

    private fun prefs(c: Context) = Perfis.prefs(c, ARQUIVO)
    private fun chave(titulo: String, serie: Boolean) = (if (serie) "s|" else "f|") + titulo

    fun versao(c: Context, titulo: String, serie: Boolean): String? =
        prefs(c).getString("v|" + chave(titulo, serie), null)

    fun origem(c: Context, titulo: String, serie: Boolean): String? =
        prefs(c).getString("o|" + chave(titulo, serie), null)

    fun idDoAddon(c: Context, titulo: String, serie: Boolean): String? =
        prefs(c).getString("i|" + chave(titulo, serie), null)?.takeIf { it.isNotBlank() }

    fun guardarEscolha(c: Context, titulo: String, serie: Boolean, versao: String, origem: String) {
        prefs(c).edit()
            .putString("v|" + chave(titulo, serie), versao)
            .putString("o|" + chave(titulo, serie), origem)
            .apply()
    }

    fun guardarIdDoAddon(c: Context, titulo: String, serie: Boolean, id: String) {
        if (id.isBlank()) return
        prefs(c).edit().putString("i|" + chave(titulo, serie), id).apply()
    }
}
