package br.com.saimo.tv

import android.app.Activity
import android.content.Context

/**
 * Para onde vão "abrir a ficha" e "assistir o canal" quando uma tela comum
 * (busca, rádios, guia, ator, links…) pede. Na TV Box ficam nulas: abrem a
 * FichaActivity e a MainActivity. O app de celular registra as dele
 * (br.com.saimo.tv.celular.RotasDoCelular), e as telas da TV Box abertas no
 * celular levam à ficha e ao player de celular.
 */
object Rotas {
    /** Abre a ficha do título no lugar da FichaActivity. */
    @Volatile var ficha: ((Context, Alvo) -> Unit)? = null
    /** Abre o canal (pelo nome; nulo = o último) no lugar da MainActivity. */
    @Volatile var canal: ((Context, String?) -> Unit)? = null
    /** Toca uma rádio (nome, endereço) no lugar do player da TV. */
    @Volatile var radio: ((Context, String, String) -> Unit)? = null
    /** Abre a conta no lugar do QR da TV (no celular: entrar com e-mail e aprovar TVs). */
    @Volatile var conta: ((Context) -> Unit)? = null

    /** Chamado logo no onCreate da FichaActivity/MainActivity: true = foi para outra tela. */
    fun desviarFicha(tela: Activity, alvo: Alvo?): Boolean {
        val r = ficha ?: return false
        if (alvo != null) r(tela, alvo)
        tela.finish(); tela.overridePendingTransition(0, 0)
        return true
    }

    fun desviarCanal(tela: Activity, nome: String?): Boolean {
        val r = canal ?: return false
        r(tela, nome)
        tela.finish(); tela.overridePendingTransition(0, 0)
        return true
    }

    /** Largura dos diálogos da TV Box: no celular, a tela toda menos uma margem. */
    fun larguraDoDialogo(c: Context): Int =
        if (BuildConfig.FLAVOR == "celular") c.resources.displayMetrics.widthPixels - (24 * c.resources.displayMetrics.density).toInt()
        else android.view.ViewGroup.LayoutParams.WRAP_CONTENT

    /** O app de celular registra as rotas dele ao abrir o processo. */
    fun iniciar() {
        if (BuildConfig.FLAVOR != "celular") return
        runCatching {
            Class.forName("br.com.saimo.tv.celular.RotasDoCelular").getField("INSTANCE").get(null)
        }
    }
}
