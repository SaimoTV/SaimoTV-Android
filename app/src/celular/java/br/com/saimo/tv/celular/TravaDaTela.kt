package br.com.saimo.tv.celular

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import br.com.saimo.tv.R

/**
 * Cadeado do player ao vivo, igual ao de filmes e séries (ToquesDoPlayer):
 * trancada, uma camada engole todo toque (deslizar não troca de canal, nada
 * abre sem querer) e tocar mostra só o cadeado de destrancar.
 */
class TravaDaTela(private val contexto: Context, private val aoMudar: (trancada: Boolean) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private val d = contexto.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    var trancada = false
        private set

    /** Vai por cima de tudo no player. */
    val vista: FrameLayout
    private val destravar: ImageView
    private val aviso: TextView
    private val sumir = Runnable { destravar.visibility = View.GONE; aviso.visibility = View.GONE }

    init {
        vista = FrameLayout(contexto).apply {
            visibility = View.GONE
            isClickable = true
            setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_UP) mostrarDestravar()
                true
            }
        }
        destravar = ImageView(contexto).apply {
            setImageResource(R.drawable.ic_lock)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(150, 0, 0, 0)) }
            val p = dp(18); setPadding(p, p, p, p)
            visibility = View.GONE
            contentDescription = contexto.getString(R.string.player_destrancar)
            setOnClickListener { destrancar() }
        }
        aviso = TextView(contexto).apply {
            text = contexto.getString(R.string.player_destrancar)
            textSize = 14f
            setTextColor(Color.WHITE)
            setShadowLayer(8f, 0f, 0f, Color.BLACK)
            visibility = View.GONE
        }
        vista.addView(destravar, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))
        vista.addView(aviso, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { topMargin = dp(70) })
    }

    fun trancar() {
        trancada = true
        vista.visibility = View.VISIBLE
        vista.bringToFront()
        destravar.visibility = View.GONE
        aviso.visibility = View.GONE
        aoMudar(true)
        Toast.makeText(contexto, R.string.player_trancada, Toast.LENGTH_SHORT).show()
    }

    fun destrancar() {
        trancada = false
        h.removeCallbacks(sumir)
        vista.visibility = View.GONE
        aoMudar(false)
    }

    /** Voltar ou toque com a tela trancada: mostra o cadeado por alguns segundos. */
    fun mostrarDestravar() {
        destravar.visibility = View.VISIBLE
        aviso.visibility = View.VISIBLE
        h.removeCallbacks(sumir)
        h.postDelayed(sumir, 2500)
    }
}
