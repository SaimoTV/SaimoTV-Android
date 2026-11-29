package br.com.saimo.tv

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/**
 * Controles de toque do player de filmes e séries no celular: play/pause grande no meio da
 * tela, dois toques na esquerda ou na direita para voltar ou avançar 10 s (cada toque
 * seguido soma mais 10), toque simples mostra/esconde os controles, e o cadeado que tranca
 * a tela contra toques sem querer. Trancada, só o cadeado que aparece ao tocar destranca.
 */
class ToquesDoPlayer(
    private val a: AppCompatActivity,
    raiz: FrameLayout,
    private val controlesAVista: () -> Boolean,
    private val alternarControles: () -> Unit,
    private val alternarPausa: () -> Unit,
    private val tocando: () -> Boolean,
    private val pular: (Int) -> Unit,
) {
    private val h = Handler(Looper.getMainLooper())
    private val d = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    var travado = false
        private set

    private val centro: ImageView
    private val cadeado: ImageView
    private val volta: TextView
    private val avanca: TextView
    private val trava: FrameLayout
    private val destravar: ImageView
    private val aviso: TextView

    private val sumirDestravar = Runnable { destravar.visibility = View.GONE; aviso.visibility = View.GONE }

    private fun circulo(alpha: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(alpha, 0, 0, 0)) }

    private fun botao(icone: Int, lado: Int, acao: () -> Unit) = ImageView(a).apply {
        setImageResource(icone)
        imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        background = circulo(120)
        val p = dp(lado / 4)
        setPadding(p, p, p, p)
        visibility = View.GONE
        setOnClickListener { acao() }
    }

    private fun flash(lado: Int) = TextView(a).apply {
        textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        background = circulo(110)
        visibility = View.GONE
    }

    init {
        // Toques no vídeo: logo acima do vídeo, abaixo da barra e dos botões.
        val gestos = View(a).apply {
            val detector = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean { alternarControles(); return true }
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val x = e.x / width.coerceAtLeast(1)
                    when {
                        x < 0.4f -> { pular(-1); piscar(volta) }
                        x > 0.6f -> { pular(1); piscar(avanca) }
                        else -> alternarPausa()
                    }
                    return true
                }
            })
            setOnTouchListener { _, ev -> detector.onTouchEvent(ev) }
        }
        raiz.addView(gestos, 1, FrameLayout.LayoutParams(-1, -1))

        centro = botao(R.drawable.ic_pause, 72) { alternarPausa() }
        raiz.addView(centro, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))

        cadeado = botao(R.drawable.ic_lock_open, 48) { trancar() }.also { it.contentDescription = a.getString(R.string.player_trancar) }
        raiz.addView(cadeado, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(24) })

        volta = flash(0).apply { text = "⏪ 10 s" }
        avanca = flash(1).apply { text = "10 s ⏩" }
        raiz.addView(volta, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(96) })
        raiz.addView(avanca, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(96) })

        // Trancada: uma camada que engole todo toque; tocar mostra só o cadeado de destrancar.
        trava = FrameLayout(a).apply {
            visibility = View.GONE
            isClickable = true
            setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_UP) mostrarDestravar()
                true
            }
        }
        destravar = ImageView(a).apply {
            setImageResource(R.drawable.ic_lock)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            background = circulo(150)
            val p = dp(18); setPadding(p, p, p, p)
            visibility = View.GONE
            contentDescription = a.getString(R.string.player_destrancar)
            setOnClickListener { destrancar() }
        }
        aviso = TextView(a).apply {
            text = a.getString(R.string.player_destrancar)
            textSize = 14f; setTextColor(Color.WHITE)
            setShadowLayer(8f, 0f, 0f, Color.BLACK)
            visibility = View.GONE
        }
        trava.addView(destravar, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))
        trava.addView(aviso, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL).apply { topMargin = dp(70) })
        raiz.addView(trava, FrameLayout.LayoutParams(-1, -1))

        a.onBackPressedDispatcher.addCallback(a, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (travado) mostrarDestravar() else { isEnabled = false; a.onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
    }

    private fun piscar(v: View) {
        v.animate().cancel()
        v.alpha = 1f; v.visibility = View.VISIBLE
        v.animate().alpha(0f).setStartDelay(450).setDuration(250).withEndAction { v.visibility = View.GONE }.start()
    }

    private fun mostrarDestravar() {
        destravar.visibility = View.VISIBLE
        aviso.visibility = View.VISIBLE
        h.removeCallbacks(sumirDestravar)
        h.postDelayed(sumirDestravar, 2500)
    }

    private fun trancar() {
        travado = true
        trava.visibility = View.VISIBLE
        trava.bringToFront()
        destravar.visibility = View.GONE; aviso.visibility = View.GONE
        sincronizar()
        // A barra e o resto saem da tela: só o vídeo.
        if (controlesAVista()) alternarControles()
        android.widget.Toast.makeText(a, R.string.player_trancada, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun destrancar() {
        travado = false
        h.removeCallbacks(sumirDestravar)
        trava.visibility = View.GONE
        sincronizar()
        if (!controlesAVista()) alternarControles()
    }

    /** Chamar quando a barra aparece ou some, ou o play/pause muda. */
    fun sincronizar() {
        val ver = controlesAVista() && !travado
        centro.visibility = if (ver) View.VISIBLE else View.GONE
        cadeado.visibility = if (ver) View.VISIBLE else View.GONE
        centro.setImageResource(if (tocando()) R.drawable.ic_pause else R.drawable.ic_play)
    }
}
