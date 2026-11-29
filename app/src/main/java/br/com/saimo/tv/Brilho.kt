package br.com.saimo.tv

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Brilho do vídeo, em todo aparelho. Na TV o sistema não deixa o app mexer na
 * luz da tela, então o brilho é uma camada escura sobre a janela do player (e
 * no celular o brilho da própria tela acompanha). O nível vale para o app todo
 * e fica guardado: 100 é o normal, 20 o mais escuro.
 */
object Brilho {
    private const val CHAVE = "brilho"
    val niveis = listOf(100, 85, 70, 55, 40, 25)

    var nivel: Int
        get() = if (Preferencias.estaPronta()) Preferencias.inteiro(CHAVE, 100).coerceIn(20, 100) else 100
        set(v) { Preferencias.definirInteiro(CHAVE, v.coerceIn(20, 100)) }

    /** Põe (ou tira) a camada escura da janela da tela e ajusta a luz do aparelho. */
    fun aplicar(activity: Activity) {
        val raiz = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        var camada = raiz.findViewWithTag<View>("brilho")
        val escuro = 1f - nivel / 100f
        if (camada == null) {
            if (escuro <= 0f) return
            camada = View(activity).apply {
                tag = "brilho"
                setBackgroundColor(0xFF000000.toInt())
                isClickable = false; isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            raiz.addView(camada, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        camada.alpha = escuro
        camada.visibility = if (escuro <= 0f) View.GONE else View.VISIBLE
        camada.bringToFront()
    }

    /** O item "Brilho" dos painéis de opções: abre a escolha do nível. */
    fun item(activity: Activity): Painel.Item =
        Painel.Item(activity.getString(R.string.brilho_titulo), activity.getString(R.string.brilho_nivel, nivel),
            icone = R.drawable.ic_brightness) { escolher(activity) }

    fun escolher(activity: Activity) {
        Painel.mostrar(activity, activity.getString(R.string.brilho_titulo), niveis.map { n ->
            Painel.Item(activity.getString(R.string.brilho_nivel, n), marcado = n == nivel) { nivel = n; aplicar(activity) }
        })
    }
}
