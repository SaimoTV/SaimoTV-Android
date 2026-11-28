package br.com.saimo.tv.celular

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextView

/** Medidas e peças de tela do app de celular (telas montadas em código, sem XML). */
internal object Ui {
    // As cores da TV Box: fundo quase preto com a aurora (fundo_celular), ciano
    // como destaque e cartões escuros translúcidos por cima.
    const val FUNDO = 0xFF0B0E14.toInt()
    const val CARTAO = 0xB80E131C.toInt()
    const val CARTAO_FORTE = 0xD9121824.toInt()
    const val CARTAO_CLARO = 0x1FFFFFFF
    const val ACENTO = 0xFF4FE3D0.toInt()
    const val ACENTO_CLARO = 0xFF7FF0E2.toInt()
    const val ACENTO_ESCURO = 0xFF2BB8A6.toInt()
    /** O violeta da aurora: segundo destaque (o som no celular). */
    const val ROXO = 0xFF8E7CF4.toInt()
    const val ACENTO_SUAVE = 0x334FE3D0
    const val BORDA = 0x24FFFFFF
    const val TEXTO = Color.WHITE
    const val SECUNDARIO = 0xFFA8B4C0.toInt()
    const val FRACO = 0x80FFFFFF.toInt()
    const val AO_VIVO = 0xFFFF4D4F.toInt()
    const val VERDE = 0xFF34D399.toInt()
    const val OURO = 0xFFFBBF24.toInt()
    const val INFO = 0xFF3B82F6.toInt()

    /** A cor do texto sobre um fundo: escuro no ciano (e em cores claras), branco no resto. */
    fun sobre(cor: Int): Int {
        val r = Color.red(cor) / 255.0; val g = Color.green(cor) / 255.0; val b = Color.blue(cor) / 255.0
        val l = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return if (Color.alpha(cor) > 0xB0 && l > 0.55) FUNDO else TEXTO
    }

    /** O fundo de todas as telas do celular: a aurora da TV Box. */
    fun fundoDaTela(context: Context) = androidx.core.content.ContextCompat.getDrawable(context, br.com.saimo.tv.R.drawable.fundo_app)

    fun dp(context: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

    fun fundo(cor: Int, raio: Float, context: Context, borda: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(cor)
            cornerRadius = dp(context, raio).toFloat()
            if (borda != null) setStroke(dp(context, 1.5f), borda)
        }

    fun texto(context: Context, tamanhoSp: Float, cor: Int = TEXTO, negrito: Boolean = false): TextView =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, tamanhoSp)
            setTextColor(cor)
            if (negrito) typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }

    /** Toque com o retorno visual do sistema (ondulação). */
    fun tocavel(v: View) {
        val ta = v.context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        v.foreground = ta.getDrawable(0)
        ta.recycle()
        v.isClickable = true
        v.isFocusable = true
    }

    fun tingir(cor: Int) = ColorStateList.valueOf(cor)
}
