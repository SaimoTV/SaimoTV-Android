package br.com.saimo.tv.celular

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.DoacaoActivity
import br.com.saimo.tv.R

/**
 * O coração do "Apoie" no topo das telas principais, como no app de sempre:
 * a cor corre pelo arco-íris e um halo pulsa em volta. Com animações
 * desligadas no sistema, fica colorido e parado.
 */
@UnstableApi
internal object BotaoApoie {
    private val CORES = intArrayOf(0xFFFF4D8D.toInt(), 0xFFA855F7.toInt(), 0xFF3B82F6.toInt(), 0xFF14B8A6.toInt(), 0xFFF59E0B.toInt(), 0xFFFF4D8D.toInt())

    fun criar(c: Context): View {
        if (br.com.saimo.tv.BuildConfig.LOJA) return View(c).apply { visibility = View.GONE }
        val lado = Ui.dp(c, 40f)
        val halo = View(c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CORES[0]) }; alpha = 0f }
        val fundo = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CORES[0]) }
        val botao = FrameLayout(c).apply {
            background = fundo
            addView(ImageView(c).apply { setImageResource(R.drawable.ic_favorite); imageTintList = Ui.tingir(Ui.TEXTO) },
                FrameLayout.LayoutParams(Ui.dp(c, 20f), Ui.dp(c, 20f), Gravity.CENTER))
        }
        val caixa = FrameLayout(c).apply {
            contentDescription = c.getString(R.string.celular_apoie)
            addView(halo, FrameLayout.LayoutParams(lado, lado, Gravity.CENTER))
            addView(botao, FrameLayout.LayoutParams(lado, lado, Gravity.CENTER))
            Ui.tocavel(this)
            setOnClickListener { c.startActivity(Intent(c, DoacaoActivity::class.java)) }
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 52f), Ui.dp(c, 52f)).apply { marginEnd = Ui.dp(c, 4f) }
        }
        val parado = Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        if (parado) return caixa
        val avaliador = ArgbEvaluator()
        val cor = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 4000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { a ->
                val f = (a.animatedValue as Float) * (CORES.size - 1)
                val i = f.toInt().coerceAtMost(CORES.size - 2)
                val v = avaliador.evaluate(f - i, CORES[i], CORES[i + 1]) as Int
                fundo.setColor(v); (halo.background as GradientDrawable).setColor(v)
            }
        }
        val pulso = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = 1600; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { a ->
                val p = a.animatedValue as Float
                botao.scaleX = 1 + p * 0.08f; botao.scaleY = botao.scaleX
                halo.alpha = 0.45f * (1 - p); halo.scaleX = 1 + p * 0.55f; halo.scaleY = halo.scaleX
            }
        }
        caixa.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { cor.start(); pulso.start() }
            override fun onViewDetachedFromWindow(v: View) { cor.cancel(); pulso.cancel() }
        })
        return caixa
    }
}
