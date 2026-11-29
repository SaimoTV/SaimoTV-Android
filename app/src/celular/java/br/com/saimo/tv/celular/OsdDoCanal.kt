package br.com.saimo.tv.celular

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.Channel
import br.com.saimo.tv.Epg
import br.com.saimo.tv.R
import coil3.load
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * O cartão do canal no player, como no app de sempre: logo grande com o número e o nome, e ao lado
 * a categoria, a resolução, o que está no ar (hora, sinopse, barra de andamento, quanto falta) e o que vem depois.
 */
internal class OsdDoCanal(private val c: Context) {

    private val hora = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val logo = ImageView(c).apply { scaleType = ImageView.ScaleType.FIT_CENTER; val p = Ui.dp(c, 8f); setPadding(p, p, p, p) }
    private val numero = Ui.texto(c, 14f, Ui.ROXO, negrito = true).apply {
        background = Ui.fundo(0x2E6366F1, 6f, c, 0x616366F1)
        setPadding(Ui.dp(c, 8f), Ui.dp(c, 2f), Ui.dp(c, 8f), Ui.dp(c, 2f))
    }
    private val nome = Ui.texto(c, 12f, negrito = true).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val categoria = pilula(Ui.SECUNDARIO, 0x12FFFFFF, 11f, borda = true)
    private val resolucao = pilula(Ui.TEXTO, 0x26FFFFFF, 10f)
    private val falta = Ui.texto(c, 11f, Ui.FRACO)
    private val titulo = Ui.texto(c, 15f, negrito = true).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val horario = Ui.texto(c, 11f, Ui.FRACO)
    private val sinopse = Ui.texto(c, 12f, Ui.SECUNDARIO).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val barra = FrameLayout(c).apply { background = Ui.fundo(0x1AFFFFFF, 2f, c) }
    private val enche = View(c).apply { setBackgroundColor(Ui.ACENTO) }
    private val depoisTitulo = Ui.texto(c, 11f, Ui.FRACO).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val depoisHora = Ui.texto(c, 11f, Ui.FRACO)
    private val depois = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(Ui.texto(c, 11f, Ui.FRACO).apply { text = "›  " })
        addView(depoisTitulo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(depoisHora)
    }
    private val semGuia = Ui.texto(c, 12f, Ui.FRACO).apply { text = c.getString(R.string.celular_sem_programacao) }
    private val programa = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    private fun pilula(cor: Int, fundo: Int, sp: Float, borda: Boolean = false) = Ui.texto(c, sp, cor, negrito = true).apply {
        background = Ui.fundo(fundo, 12f, c, if (borda) 0x1AFFFFFF else null)
        setPadding(Ui.dp(c, 8f), Ui.dp(c, 2f), Ui.dp(c, 8f), Ui.dp(c, 2f))
    }

    val vista: View = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        background = Ui.fundo(0xE60B0E14.toInt(), 18f, c, Ui.BORDA)
        setPadding(Ui.dp(c, 14f), Ui.dp(c, 12f), Ui.dp(c, 14f), Ui.dp(c, 12f))
        // Esquerda: logo, número, nome.
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(FrameLayout(c).apply {
                background = Ui.fundo(0x0DFFFFFF, 10f, c)
                addView(logo, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(Ui.dp(c, 84f), Ui.dp(c, 54f)))
            addView(numero, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(c, 6f) })
            addView(nome, LinearLayout.LayoutParams(Ui.dp(c, 92f), -2).apply { topMargin = Ui.dp(c, 4f) })
        }, LinearLayout.LayoutParams(Ui.dp(c, 92f), ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(View(c).apply { setBackgroundColor(0x14FFFFFF) },
            LinearLayout.LayoutParams(Ui.dp(c, 1f), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = Ui.dp(c, 12f); marginEnd = Ui.dp(c, 12f) })
        // Direita: o programa.
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(categoria); addView(resolucao, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(c, 6f) })
                addView(View(c), LinearLayout.LayoutParams(0, 1, 1f)); addView(falta)
            })
            addView(programa, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 8f) })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        programa.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(titulo, LinearLayout.LayoutParams(0, -2, 1f)); addView(horario, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(c, 8f) })
        })
        programa.addView(sinopse, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 3f) })
        programa.addView(barra, LinearLayout.LayoutParams(-1, Ui.dp(c, 3f)).apply { topMargin = Ui.dp(c, 8f) })
        barra.addView(enche, FrameLayout.LayoutParams(0, -1))
        programa.addView(depois, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 6f) })
    }

    private var larguraBarra = 0f
    private var fracao = 0f

    init {
        barra.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            larguraBarra = (r - l).toFloat(); enche.layoutParams = (enche.layoutParams as FrameLayout.LayoutParams).apply { width = (larguraBarra * fracao).toInt() }
        }
    }

    fun atualizar(canal: Channel, posicao: Int?, resolucaoVideo: String) {
        if (logo.tag != canal.logo) { logo.tag = canal.logo; logo.setImageDrawable(null); if (!canal.logo.isNullOrBlank()) logo.load(canal.logo) }
        numero.visibility = if (posicao != null) View.VISIBLE else View.GONE
        numero.text = posicao?.toString()?.padStart(2, '0').orEmpty()
        nome.text = canal.name
        categoria.text = Categorias.de(canal)
        resolucao.visibility = if (resolucaoVideo.isBlank()) View.GONE else View.VISIBLE
        resolucao.text = resolucaoVideo
        val agora = System.currentTimeMillis()
        val nn = Epg.nowNext(canal.name, agora)
        val atual = nn?.first?.takeIf { it.isOnAir(agora) }
        // programa já mostrado é trocado pela mensagem de "sem informação" quando não há guia
        programa.removeView(semGuia)
        if (atual == null) {
            falta.text = ""
            for (i in 0 until programa.childCount) programa.getChildAt(i).visibility = View.GONE
            programa.addView(semGuia); return
        }
        for (i in 0 until programa.childCount) programa.getChildAt(i).visibility = View.VISIBLE
        titulo.text = atual.title
        horario.text = hora.format(Date(atual.start)) + " – " + hora.format(Date(atual.stop))
        val desc = atual.description?.trim().orEmpty()
        sinopse.visibility = if (desc.isEmpty()) View.GONE else View.VISIBLE; sinopse.text = desc
        fracao = atual.progress(agora).coerceIn(0f, 1f)
        enche.layoutParams = (enche.layoutParams as FrameLayout.LayoutParams).apply { width = (larguraBarra * fracao).toInt() }
        val min = ((atual.stop - agora) / 60_000).toInt().coerceAtLeast(0)
        falta.text = if (min >= 60) c.getString(R.string.celular_falta_hm, min / 60, min % 60) else c.getString(R.string.celular_falta_m, min)
        val prox = nn.second
        depois.visibility = if (prox == null) View.GONE else View.VISIBLE
        if (prox != null) { depoisTitulo.text = prox.title; depoisHora.text = hora.format(Date(prox.start)) }
    }
}
