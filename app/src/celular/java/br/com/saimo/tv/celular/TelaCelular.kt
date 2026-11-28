package br.com.saimo.tv.celular

import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import br.com.saimo.tv.R

/**
 * Base das telas de toque do celular no jeito da TV Box: a aurora ao fundo,
 * voltar e título em cima, cartões escuros translúcidos e o ciano de destaque.
 * Quem herda monta o conteúdo em [montar], dentro de [corpo] (rola sozinho).
 */
abstract class TelaCelular : AppCompatActivity() {

    protected lateinit var corpo: LinearLayout
    protected lateinit var rolagem: ScrollView
    private lateinit var titulo: TextView
    private lateinit var subtitulo: TextView

    protected abstract fun montar()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.fundoDaTela(context) }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(0, b.top, 0, b.bottom); insets
        }
        raiz.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(16), dp(6))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_arrow_back); imageTintList = Ui.tingir(Ui.TEXTO)
                val p = dp(9); setPadding(p, p, p, p)
                background = Ui.fundo(0x26FFFFFF, 20f, context)
                contentDescription = getString(R.string.celular_voltar)
                Ui.tocavel(this); setOnClickListener { onBackPressedDispatcher.onBackPressed() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                titulo = Ui.texto(context, 22f, negrito = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
                subtitulo = Ui.texto(context, 13f, Ui.SECUNDARIO).apply { visibility = View.GONE; maxLines = 2 }
                addView(titulo); addView(subtitulo)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(32)) }
        rolagem = ScrollView(this).apply { addView(corpo); isVerticalScrollBarEnabled = false; isFillViewport = true }
        raiz.addView(rolagem, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        refazer()
    }

    protected fun titulo(t: String, sub: String? = null) {
        titulo.text = t
        subtitulo.text = sub.orEmpty(); subtitulo.visibility = if (sub.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    /** Monta de novo, no mesmo ponto da rolagem. */
    protected fun refazer() {
        if (isFinishing || isDestroyed) return
        val y = rolagem.scrollY
        corpo.removeAllViews()
        montar()
        rolagem.post { rolagem.scrollTo(0, y) }
    }

    // ---------- peças ----------

    protected fun dp(v: Int) = Ui.dp(this, v.toFloat())
    protected fun texto(sp: Float, cor: Int = Ui.TEXTO, negrito: Boolean = false) = Ui.texto(this, sp, cor, negrito)

    protected fun secao(t: String) = corpo.addView(texto(12f, Ui.ACENTO_CLARO, negrito = true).apply {
        text = t.uppercase(); letterSpacing = 0.1f; setPadding(dp(4), dp(20), 0, dp(2))
    })

    protected fun paragrafo(t: String, cor: Int = Ui.SECUNDARIO) = corpo.addView(texto(14f, cor).apply {
        text = t; setLineSpacing(0f, 1.15f); setPadding(dp(2), dp(8), dp(2), 0)
    })

    protected fun cartao(borda: Int = Ui.BORDA, aoTocar: (() -> Unit)? = null, conteudo: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.fundo(Ui.CARTAO, 16f, context, borda)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            if (aoTocar != null) { Ui.tocavel(this); setOnClickListener { aoTocar() } }
            conteudo()
        }.also { corpo.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }

    /** Linha de menu: ícone, título, detalhe e a seta (ou um valor à direita). */
    protected fun item(icone: Int, t: String, detalhe: String? = null, valor: String? = null, destaque: Boolean = false, aoTocar: () -> Unit) {
        corpo.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(Ui.CARTAO, 16f, context, if (destaque) Ui.ACENTO else Ui.BORDA)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            if (icone != 0) addView(FrameLayout(context).apply {
                background = Ui.fundo(Ui.ACENTO_SUAVE, 12f, context)
                addView(ImageView(context).apply { setImageResource(icone); imageTintList = Ui.tingir(Ui.ACENTO_CLARO) }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(14) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(texto(16f, negrito = true).apply { text = t })
                if (!detalhe.isNullOrBlank()) addView(texto(13f, Ui.SECUNDARIO).apply { text = detalhe; setPadding(0, dp(2), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (valor != null) addView(texto(13f, Ui.ACENTO_CLARO, negrito = true).apply { text = valor; setPadding(dp(8), 0, dp(4), 0) })
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_chevron_right); imageTintList = Ui.tingir(Ui.SECUNDARIO) }, LinearLayout.LayoutParams(dp(20), dp(20)))
            Ui.tocavel(this); setOnClickListener { aoTocar() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    protected fun campo(dica: String, tipo: Int = InputType.TYPE_CLASS_TEXT, valor: String = ""): EditText = EditText(this).apply {
        hint = dica; inputType = tipo; isSingleLine = true; setText(valor)
        setTextColor(Ui.TEXTO); setHintTextColor(Ui.FRACO); textSize = 16f
        background = Ui.fundo(0x66000000, 12f, context, Ui.BORDA)
        setPadding(dp(14), dp(13), dp(14), dp(13))
    }.also { corpo.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }

    protected fun botao(rotulo: String, primario: Boolean = true, icone: Int = 0, cor: Int = Ui.ACENTO, aoTocar: () -> Unit): TextView =
        texto(16f, if (primario) Ui.sobre(cor) else Ui.TEXTO, negrito = true).apply {
            text = rotulo; gravity = Gravity.CENTER
            if (icone != 0) { setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, 0, 0); compoundDrawableTintList = Ui.tingir(if (primario) Ui.sobre(cor) else Ui.ACENTO_CLARO); compoundDrawablePadding = dp(10) }
            background = if (primario) Ui.fundo(cor, 16f, context) else Ui.fundo(Ui.CARTAO_FORTE, 16f, context, Ui.BORDA)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            Ui.tocavel(this); setOnClickListener { aoTocar() }
        }.also { corpo.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }) }

    protected fun link(rotulo: String, cor: Int = Ui.ACENTO_CLARO, aoTocar: () -> Unit) = corpo.addView(texto(15f, cor, negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER; setPadding(dp(8), dp(14), dp(8), dp(6))
        Ui.tocavel(this); setOnClickListener { aoTocar() }
    }, LinearLayout.LayoutParams(-1, -2))

    protected fun aviso(t: String, erro: Boolean = true) = corpo.addView(texto(14f, if (erro) 0xFFF87171.toInt() else Ui.VERDE).apply {
        text = t; gravity = Gravity.CENTER; setPadding(dp(8), dp(12), dp(8), 0)
    }, LinearLayout.LayoutParams(-1, -2))

    protected fun carregando() = corpo.addView(ProgressBar(this).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO) },
        LinearLayout.LayoutParams(dp(32), dp(32)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16) })

    protected fun espaco(altura: Int) = corpo.addView(View(this), LinearLayout.LayoutParams(-1, dp(altura)))

    protected fun semFundo(v: View) { v.setBackgroundColor(Color.TRANSPARENT) }
}
