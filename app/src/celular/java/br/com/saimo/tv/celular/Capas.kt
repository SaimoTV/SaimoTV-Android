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
    /** Mostra o "x" no canto e vale também no toque longo: tira o título da fileira (Continuar assistindo). */
    val aoRemover: (() -> Unit)? = null,
    /** Logo de canal: cartão largo com a imagem inteira (sem cortar), em vez de capa 2:3. */
    val logo: Boolean = false,
)

/** Uma fileira com título e capas na horizontal. */
internal data class Fileira(val titulo: String, val itens: List<Poster>, val acaoTitulo: (() -> Unit)? = null,
    /** O destaque do topo, como na TV Box: cartões largos com a imagem do título ao fundo. */
    val heroi: Boolean = false,
    /** Fileira de categorias (cartões coloridos com capas), como no On Demand da TV Box. */
    val categorias: List<Categoria>? = null)

/** Um cartão de categoria: nome, ícone, cor e até três capas em leque. */
internal data class Categoria(val nome: String, val icone: Int, val cor: Int, val capas: List<String>,
                              val detalhe: String? = null, val aoTocar: () -> Unit = {})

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
        val remover: ImageView = raiz.findViewWithTag("rem")
        var pedido: String? = null
    }

    override fun getItemViewType(position: Int) = if (itens[position].logo) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val c = parent.context
        val logo = viewType == 1
        val largura = Ui.dp(c, if (logo) larguraDp * 1.05f else larguraDp)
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
        quadro.addView(ImageView(c).apply {
            tag = "img"
            if (logo) { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(Ui.dp(c, 12f), Ui.dp(c, 12f), Ui.dp(c, 12f), Ui.dp(c, 12f)) }
            else scaleType = ImageView.ScaleType.CENTER_CROP
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        quadro.addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            tag = "bar"; max = 1000
            progressTintList = Ui.tingir(Ui.ACENTO)
            progressBackgroundTintList = Ui.tingir(0x66000000)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 4f), Gravity.BOTTOM))
        quadro.addView(ImageView(c).apply {
            tag = "rem"; visibility = View.GONE
            setImageResource(br.com.saimo.tv.R.drawable.ic_close)
            setBackgroundResource(br.com.saimo.tv.R.drawable.bg_remover_continuar)
            imageTintList = Ui.tingir(Ui.TEXTO)
            val m = Ui.dp(c, 6f)
            setPadding(Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 5f))
            contentDescription = c.getString(br.com.saimo.tv.R.string.inicio_remover_continuar)
            layoutParams = FrameLayout.LayoutParams(Ui.dp(c, 28f), Ui.dp(c, 28f), Gravity.TOP or Gravity.END).apply { setMargins(0, m, m, 0) }
        })
        coluna.addView(quadro, LinearLayout.LayoutParams(largura, (largura * (if (logo) 0.66f else 1.5f)).toInt()))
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
        holder.remover.visibility = if (p.aoRemover != null) View.VISIBLE else View.GONE
        holder.remover.setOnClickListener { p.aoRemover?.invoke() }
        holder.itemView.setOnLongClickListener { p.aoRemover?.let { it(); true } ?: false }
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

    class Holder(raiz: View, val titulo: TextView, val mais: TextView, val lista: RecyclerView, val adapter: CapasAdapter) : RecyclerView.ViewHolder(raiz) {
        var heroi: HeroiAdapter? = null
        var cats: CategoriasAdapter? = null
    }

    override fun getItemViewType(position: Int) = when { fileiras[position].heroi -> 1; fileiras[position].categorias != null -> 2; else -> 0 }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val c = parent.context
        if (viewType == 1) {
            val lista = RecyclerView(c).apply {
                layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false)
                clipToPadding = false
                setPadding(Ui.dp(c, 12f), Ui.dp(c, 6f), Ui.dp(c, 12f), Ui.dp(c, 4f))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                androidx.recyclerview.widget.PagerSnapHelper().attachToRecyclerView(this)
            }
            val heroi = HeroiAdapter(escopo, aoTocar)
            lista.adapter = heroi
            return Holder(lista, Ui.texto(c, 1f), Ui.texto(c, 1f), lista, CapasAdapter(escopo, aoTocar = aoTocar)).also { it.heroi = heroi }
        }
        if (viewType == 2) {
            val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(c, 10f), 0, Ui.dp(c, 4f))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
            val titulo = Ui.texto(c, 17f, negrito = true).apply { setPadding(Ui.dp(c, 16f), 0, 0, Ui.dp(c, 8f)) }
            raiz.addView(titulo)
            val lista = RecyclerView(c).apply {
                layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false)
                clipToPadding = false; setPadding(Ui.dp(c, 12f), 0, Ui.dp(c, 12f), 0)
            }
            val cats = CategoriasAdapter()
            lista.adapter = cats
            raiz.addView(lista)
            return Holder(raiz, titulo, Ui.texto(c, 1f), lista, CapasAdapter(escopo, aoTocar = aoTocar)).also { it.cats = cats }
        }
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
        holder.heroi?.let { it.mostrar(f.itens); return }
        holder.cats?.let { holder.titulo.text = f.titulo; it.mostrar(f.categorias.orEmpty()); return }
        holder.titulo.text = f.titulo
        holder.mais.visibility = if (f.acaoTitulo != null) View.VISIBLE else View.GONE
        holder.mais.setOnClickListener { f.acaoTitulo?.invoke() }
        holder.adapter.mostrar(f.itens)
        holder.lista.scrollToPosition(0)
    }

    override fun getItemCount() = fileiras.size
}

/**
 * O destaque do topo (TV Box): cartões largos, um por vez na tela, com a imagem
 * larga do título (TMDB) ao fundo, o nome, o ano e os gêneros, e a sinopse.
 */
internal class HeroiAdapter(
    private val escopo: LifecycleCoroutineScope,
    private val aoTocar: (Poster) -> Unit,
) : RecyclerView.Adapter<HeroiAdapter.H>() {
    private var itens: List<Poster> = emptyList()
    fun mostrar(novos: List<Poster>) { itens = novos; notifyDataSetChanged() }

    class H(raiz: View, val fundo: ImageView, val titulo: TextView, val meta: TextView, val sinopse: TextView) : RecyclerView.ViewHolder(raiz) {
        var tarefa: kotlinx.coroutines.Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): H {
        val c = parent.context
        val largura = (c.resources.displayMetrics.widthPixels - Ui.dp(c, 36f))
        val raiz = FrameLayout(c).apply {
            layoutParams = RecyclerView.LayoutParams(largura, (largura * 0.62f).toInt()).apply { marginStart = Ui.dp(c, 4f); marginEnd = Ui.dp(c, 4f) }
            background = Ui.fundo(Ui.CARTAO_FORTE, 18f, c); clipToOutline = true
            Ui.tocavel(this)
        }
        val fundo = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        raiz.addView(fundo, FrameLayout.LayoutParams(-1, -1))
        raiz.addView(View(c).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x330B0E14, 0xE60B0E14.toInt()))
        }, FrameLayout.LayoutParams(-1, -1))
        val textos = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(c, 16f), 0, Ui.dp(c, 16f), Ui.dp(c, 14f))
        }
        val titulo = Ui.texto(c, 22f, negrito = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        val meta = Ui.texto(c, 13f, Ui.ACENTO, negrito = true).apply { maxLines = 1; setPadding(0, Ui.dp(c, 3f), 0, 0) }
        val sinopse = Ui.texto(c, 13f, 0xD9FFFFFF.toInt()).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, Ui.dp(c, 4f), 0, 0) }
        textos.addView(titulo); textos.addView(meta); textos.addView(sinopse)
        raiz.addView(textos, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return H(raiz, fundo, titulo, meta, sinopse)
    }

    override fun onBindViewHolder(h: H, position: Int) {
        val p = itens[position]
        h.titulo.text = p.titulo
        h.meta.text = listOfNotNull(p.detalhe, h.itemView.context.getString(if (p.alvo.serie) br.com.saimo.tv.R.string.vod_series else br.com.saimo.tv.R.string.vod_filmes)).joinToString("  ·  ")
        h.sinopse.text = ""
        h.fundo.load(p.capa) { crossfade(true) }
        h.itemView.setOnClickListener { aoTocar(p) }
        h.tarefa?.cancel()
        h.tarefa = escopo.launch(semDerrubar) {
            val f = br.com.saimo.tv.Detalhes.de(p.alvo.titulo, p.alvo.serie, p.alvo.tmdbId.takeIf { it > 0 }) ?: return@launch
            if (h.bindingAdapterPosition != position) return@launch
            f.fundo?.let { h.fundo.load(it) { crossfade(true) } }
            h.sinopse.text = f.sinopse
            val ano = f.ano.ifBlank { p.detalhe.orEmpty() }
            h.meta.text = (listOf(ano) + f.generos.take(2)).filter { it.isNotBlank() }.joinToString("  ·  ")
                .ifBlank { h.meta.text.toString() }
        }
    }

    override fun getItemCount() = itens.size
}

/** Cartões de categoria, como os do On Demand da TV Box: cor, ícone, nome e capas em leque. */
internal class CategoriasAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var itens: List<Categoria> = emptyList()
    fun mostrar(novos: List<Categoria>) { itens = novos; notifyDataSetChanged() }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        object : RecyclerView.ViewHolder(FrameLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(Ui.dp(context, 168f), Ui.dp(context, 104f)).apply { marginStart = Ui.dp(context, 4f); marginEnd = Ui.dp(context, 4f) }
            clipToOutline = true
            Ui.tocavel(this)
        }) {}

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        val cat = itens[position]
        val v = h.itemView as FrameLayout
        val c = v.context
        v.removeAllViews()
        v.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf((cat.cor and 0x00FFFFFF) or 0x66000000, 0xE6121824.toInt())).apply { cornerRadius = Ui.dp(c, 16f).toFloat(); setStroke(Ui.dp(c, 1f), (cat.cor and 0x00FFFFFF) or 0x80000000.toInt()) }
        // Capas em leque, à direita.
        cat.capas.take(3).forEachIndexed { i, url ->
            v.addView(ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                background = Ui.fundo(Ui.CARTAO_FORTE, 8f, c)
                rotation = (i - 1) * 9f; elevation = Ui.dp(c, (2 + i).toFloat()).toFloat()
                load(url) { crossfade(true) }
            }, FrameLayout.LayoutParams(Ui.dp(c, 46f), Ui.dp(c, 68f), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = Ui.dp(c, (8 + (2 - i) * 18).toFloat()) })
        }
        v.addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM
            setPadding(Ui.dp(c, 12f), Ui.dp(c, 10f), Ui.dp(c, 8f), Ui.dp(c, 10f))
            addView(ImageView(c).apply { setImageResource(cat.icone); imageTintList = Ui.tingir(cat.cor) }, LinearLayout.LayoutParams(Ui.dp(c, 24f), Ui.dp(c, 24f)))
            addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
            addView(Ui.texto(c, 16f, negrito = true).apply { text = cat.nome; setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt()) })
            cat.detalhe?.let { addView(Ui.texto(c, 11f, cat.cor, negrito = true).apply { text = it }) }
        }, FrameLayout.LayoutParams(-1, -1))
        v.setOnClickListener { cat.aoTocar() }
    }

    override fun getItemCount() = itens.size
}

internal fun Context.abrirFicha(alvo: Alvo) {
    startActivity(alvo.em(android.content.Intent(this, CelularFichaActivity::class.java)))
}
