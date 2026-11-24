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
    const val FUNDO = 0xFF0B0E14.toInt()
    const val CARTAO = 0xFF151A23.toInt()
    const val CARTAO_FORTE = 0xFF1E2530.toInt()
    const val ACENTO = 0xFF4FE3D0.toInt()
    const val TEXTO = Color.WHITE
    const val SECUNDARIO = 0xFFA8B4C0.toInt()
    const val FRACO = 0x66FFFFFF
    const val AO_VIVO = 0xFFFF4D4F.toInt()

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
