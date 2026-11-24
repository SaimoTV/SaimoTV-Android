package br.com.saimo.tv.celular

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.saimo.tv.Alvo
import br.com.saimo.tv.Capas
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.launch

/** Um título num cartão de capa (filme, série, anime, dorama). */
internal data class Poster(
    val alvo: Alvo,
    val capa: String,
    val titulo: String = alvo.titulo,
    val detalhe: String? = null,
    val progresso: Float? = null,
    val aoTocar: (() -> Unit)? = null,
)

/** Uma fileira com título e capas na horizontal. */
internal data class Fileira(val titulo: String, val itens: List<Poster>, val acaoTitulo: (() -> Unit)? = null)

/**
 * Capas na horizontal. Sem capa no catálogo, procura no TMDB pelo nome (uma vez
 * por título; a resposta fica guardada em [Capas]).
 */
internal class CapasAdapter(
    private val escopo: LifecycleCoroutineScope,
    private val larguraDp: Float = 118f,
    private val aoTocar: (Poster) -> Unit,
) : RecyclerView.Adapter<CapasAdapter.Holder>() {

    var itens: List<Poster> = emptyList()
        private set

    fun mostrar(novos: List<Poster>) { itens = novos; notifyDataSetChanged() }

    class Holder(raiz: View) : RecyclerView.ViewHolder(raiz) {
        val imagem: ImageView = raiz.findViewWithTag("img")
        val inicial: TextView = raiz.findViewWithTag("ini")
        val titulo: TextView = raiz.findViewWithTag("tit")
        val detalhe: TextView = raiz.findViewWithTag("det")
        val barra: ProgressBar = raiz.findViewWithTag("bar")
        var pedido: String? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val c = parent.context
        val largura = Ui.dp(c, larguraDp)
        val coluna = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(largura, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = Ui.dp(c, 5f); marginEnd = Ui.dp(c, 5f)
            }
            Ui.tocavel(this)
        }
        val quadro = FrameLayout(c).apply {
            background = Ui.fundo(Ui.CARTAO, 10f, c)
            clipToOutline = true
        }
        quadro.addView(Ui.texto(c, 30f, Ui.SECUNDARIO, negrito = true).apply { tag = "ini"; gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        quadro.addView(ImageView(c).apply { tag = "img"; scaleType = ImageView.ScaleType.CENTER_CROP },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        quadro.addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            tag = "bar"; max = 1000
            progressTintList = Ui.tingir(Ui.ACENTO)
            progressBackgroundTintList = Ui.tingir(0x66000000)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 4f), Gravity.BOTTOM))
        coluna.addView(quadro, LinearLayout.LayoutParams(largura, (largura * 1.5f).toInt()))
        coluna.addView(Ui.texto(c, 13f).apply {
            tag = "tit"; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, Ui.dp(c, 6f), 0, 0)
        })
        coluna.addView(Ui.texto(c, 11f, Ui.SECUNDARIO).apply { tag = "det"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        return Holder(coluna)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val p = itens[position]
        holder.titulo.text = p.titulo
        holder.detalhe.text = p.detalhe.orEmpty()
        holder.detalhe.visibility = if (p.detalhe.isNullOrBlank()) View.GONE else View.VISIBLE
        holder.inicial.text = p.alvo.titulo.trim().take(1).uppercase()
        holder.inicial.visibility = View.VISIBLE
        holder.barra.visibility = if (p.progresso != null && p.progresso > 0f) View.VISIBLE else View.GONE
        holder.barra.progress = ((p.progresso ?: 0f) * 1000).toInt()
        holder.imagem.setImageDrawable(null)
        holder.pedido = p.alvo.titulo
        if (p.capa.isNotBlank()) carregar(holder, p.capa)
        else escopo.launch(semDerrubar) {
            val achada = Capas.capa(p.alvo.titulo, p.alvo.serie)
            if (achada != null && holder.pedido == p.alvo.titulo) carregar(holder, achada)
        }
        holder.itemView.setOnClickListener { p.aoTocar?.invoke() ?: aoTocar(p) }
    }

    private fun carregar(holder: Holder, url: String) {
        holder.imagem.load(url) {
            crossfade(true)
            listener(onSuccess = { _, _ -> holder.inicial.visibility = View.INVISIBLE })
        }
    }

    override fun getItemCount() = itens.size
}

/** Fileiras na vertical, cada uma com o título e as capas dela. */
internal class FileirasAdapter(
    private val escopo: LifecycleCoroutineScope,
    private val aoTocar: (Poster) -> Unit,
) : RecyclerView.Adapter<FileirasAdapter.Holder>() {

    private var fileiras: List<Fileira> = emptyList()
    private val pool = RecyclerView.RecycledViewPool()

    fun mostrar(novas: List<Fileira>) { fileiras = novas; notifyDataSetChanged() }

    class Holder(raiz: View, val titulo: TextView, val mais: TextView, val lista: RecyclerView, val adapter: CapasAdapter) : RecyclerView.ViewHolder(raiz)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val c = parent.context
        val raiz = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(0, Ui.dp(c, 10f), 0, Ui.dp(c, 6f))
        }
        val cabeca = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 16f), 0, Ui.dp(c, 12f), Ui.dp(c, 8f))
        }
        val titulo = Ui.texto(c, 17f, negrito = true)
        cabeca.addView(titulo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val mais = Ui.texto(c, 13f, Ui.ACENTO, negrito = true).apply {
            text = c.getString(br.com.saimo.tv.R.string.celular_ver_tudo)
            setPadding(Ui.dp(c, 8f), Ui.dp(c, 4f), Ui.dp(c, 8f), Ui.dp(c, 4f))
            Ui.tocavel(this)
        }
        cabeca.addView(mais)
        raiz.addView(cabeca)
        val adapter = CapasAdapter(escopo, aoTocar = aoTocar)
        val lista = RecyclerView(c).apply {
            layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false)
            this.adapter = adapter
            setRecycledViewPool(pool)
            clipToPadding = false
            setPadding(Ui.dp(c, 11f), 0, Ui.dp(c, 11f), 0)
        }
        raiz.addView(lista)
        return Holder(raiz, titulo, mais, lista, adapter)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val f = fileiras[position]
        holder.titulo.text = f.titulo
        holder.mais.visibility = if (f.acaoTitulo != null) View.VISIBLE else View.GONE
        holder.mais.setOnClickListener { f.acaoTitulo?.invoke() }
        holder.adapter.mostrar(f.itens)
        holder.lista.scrollToPosition(0)
    }

    override fun getItemCount() = fileiras.size
}

internal fun Context.abrirFicha(alvo: Alvo) {
    startActivity(alvo.em(android.content.Intent(this, CelularFichaActivity::class.java)))
}
