package br.com.saimo.tv.celular

import android.app.Activity
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import br.com.saimo.tv.Channel
import br.com.saimo.tv.Parental
import br.com.saimo.tv.Perfis
import br.com.saimo.tv.R

/**
 * Canais trancados e ocultos, de cada perfil.
 *
 * - Trancado: aparece na lista com um cadeado e só toca com a senha do
 *   controle parental (a mesma dos Ajustes, padrão 0000). Depois da senha
 *   fica aberto até o app fechar. No perfil Kids a senha nunca confere.
 * - Oculto: some da lista, dos favoritos e da troca de canal; volta em
 *   Mais > Canais ocultos.
 */
internal object CanaisDaPessoa {

    private const val ARQUIVO = "canais_da_pessoa"
    private const val TRANCADOS = "trancados"
    private const val OCULTOS = "ocultos"

    /** Liberados com a senha nesta abertura do app. */
    private val liberados = mutableSetOf<String>()

    private fun prefs(c: Context) = Perfis.prefs(c, ARQUIVO)
    private fun ler(c: Context, chave: String): Set<String> = prefs(c).getStringSet(chave, emptySet()).orEmpty()
    private fun gravar(c: Context, chave: String, v: Set<String>) { prefs(c).edit().putStringSet(chave, v.toSet()).apply() }

    fun trancados(c: Context) = ler(c, TRANCADOS)
    fun ocultos(c: Context) = ler(c, OCULTOS)
    fun trancado(c: Context, nome: String) = nome in trancados(c)

    fun peneirar(c: Context, canais: List<Channel>): List<Channel> {
        val fora = ocultos(c)
        return if (fora.isEmpty()) canais else canais.filterNot { it.name in fora }
    }

    fun ocultar(c: Context, nome: String) = gravar(c, OCULTOS, ocultos(c) + nome)
    fun reexibir(c: Context, nome: String) = gravar(c, OCULTOS, ocultos(c) - nome)

    fun precisaSenha(c: Context, nome: String) = trancado(c, nome) && nome !in liberados

    /** Toca [abrir] se o canal estiver livre; trancado, pede a senha antes. */
    fun abrir(a: Activity, nome: String, abrir: () -> Unit) {
        if (!precisaSenha(a, nome)) { abrir(); return }
        pedirSenha(a, a.getString(R.string.celular_canal_trancado, nome)) { liberados += nome; abrir() }
    }

    /** Trancar não pede senha; destrancar pede (senão qualquer um destranca). */
    fun alternarTranca(a: Activity, nome: String, depois: () -> Unit) {
        if (!trancado(a, nome)) {
            gravar(a, TRANCADOS, trancados(a) + nome)
            Toast.makeText(a, a.getString(R.string.celular_canal_trancou, nome), Toast.LENGTH_SHORT).show()
            depois(); return
        }
        pedirSenha(a, a.getString(R.string.celular_canal_destrancar, nome)) {
            gravar(a, TRANCADOS, trancados(a) - nome)
            liberados -= nome
            depois()
        }
    }

    fun pedirSenha(a: Activity, titulo: String, ok: () -> Unit) {
        if (a.isFinishing || a.isDestroyed) return
        val campo = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = a.getString(R.string.celular_senha_parental_dica)
            filters = arrayOf(android.text.InputFilter.LengthFilter(4))
        }
        val moldura = android.widget.FrameLayout(a).apply {
            val p = Ui.dp(a, 20f); setPadding(p, Ui.dp(a, 8f), p, 0)
            addView(campo)
        }
        AlertDialog.Builder(a)
            .setTitle(titulo)
            .setView(moldura)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (Parental.conferir(a, campo.text.toString())) ok()
                else Toast.makeText(a, R.string.celular_senha_errada, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        campo.requestFocus()
    }
}
