package br.com.saimo.tv.celular

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.Channel
import br.com.saimo.tv.Epg
import br.com.saimo.tv.Favorites
import br.com.saimo.tv.R
import coil3.load

/**
 * Lista de canais na lateral esquerda do player ao vivo, como no TV Box: o
 * canal continua tocando atrás e a pessoa navega pelas categorias e pelos
 * canais sem sair dele. Abre pelo botão de lista ou deslizando a partir da
 * borda esquerda; fecha tocando fora, deslizando para a esquerda ou no voltar.
 *
 * [aoEscolher] recebe a lista da categoria escolhida e a posição do canal nela:
 * o player passa a trocar de canal (para cima/baixo) dentro dessa categoria.
 */
class GavetaDeCanais(
    private val contexto: Context,
    private val todos: () -> List<Channel>,
    private val numero: (Channel) -> Int?,
    private val aoEscolher: (lista: List<Channel>, indice: Int) -> Unit,
) {
    private val d = contexto.resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    /** Camada inteira (fundo escurecido + painel). Vai por cima de tudo no player. */
    val vista: FrameLayout
    private val painel: LinearLayout
    private val pilulas: LinearLayout
    private val rolagemPilulas: HorizontalScrollView
    private val lista: RecyclerView
    private val adaptador = Adaptador()

    private var categoria: String = TODOS
    private var tocando: String? = null

    val aberta: Boolean get() = vista.visibility == View.VISIBLE

    init {
        val largura = minOf(dp(380f), (contexto.resources.displayMetrics.widthPixels * 0.86f).toInt())
        vista = FrameLayout(contexto).apply {
            visibility = View.GONE
            setBackgroundColor(0x66000000)
            isClickable = true
            // Toque fora do painel fecha.
            setOnClickListener { fechar() }
        }
        painel = LinearLayout(contexto).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF00B0E14.toInt())
            isClickable = true
            setPadding(0, dp(14f), 0, 0)
        }
        val cabecalho = LinearLayout(contexto).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), 0, dp(6f), dp(8f))
        }
        cabecalho.addView(Ui.texto(contexto, 20f, negrito = true).apply { text = contexto.getString(R.string.celular_canais_titulo) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        cabecalho.addView(ImageView(contexto).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = Ui.tingir(Ui.TEXTO)
            contentDescription = contexto.getString(R.string.celular_fechar)
            val p = dp(10f); setPadding(p, p, p, p)
            Ui.tocavel(this)
            setOnClickListener { fechar() }
        }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        painel.addView(cabecalho)

        pilulas = LinearLayout(contexto).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(14f), 0, dp(14f), dp(10f)) }
        rolagemPilulas = HorizontalScrollView(contexto).apply { isHorizontalScrollBarEnabled = false; addView(pilulas) }
        painel.addView(rolagemPilulas)

        lista = RecyclerView(contexto).apply {
            layoutManager = LinearLayoutManager(contexto)
            adapter = adaptador
            clipToPadding = false
            setPadding(0, 0, 0, dp(16f))
        }
        painel.addView(lista, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        vista.addView(painel, FrameLayout.LayoutParams(largura, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))

        // Deslizar o painel para a esquerda fecha.
        var x0 = 0f
        painel.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> x0 = e.rawX
                MotionEvent.ACTION_UP -> if (x0 - e.rawX > dp(60f)) fechar()
            }
            false
        }
    }

    /** Abre com o canal que está tocando marcado e visível. */
    fun abrir(canalAtual: Channel?, categoriaAtual: String?) {
        tocando = canalAtual?.name
        categoria = categoriaAtual ?: TODOS
        montarPilulas()
        mostrarCategoria(rolarAteAtual = true)
        vista.visibility = View.VISIBLE
        painel.translationX = -painel.layoutParams.width.toFloat()
        painel.animate().translationX(0f).setDuration(180).start()
        vista.alpha = 0f
        vista.animate().alpha(1f).setDuration(180).start()
    }

    fun fechar() {
        if (!aberta) return
        painel.animate().translationX(-painel.width.toFloat()).setDuration(160).start()
        vista.animate().alpha(0f).setDuration(160).withEndAction { vista.visibility = View.GONE }.start()
    }

    /** O canal mudou (deslizar, setas): a marcação acompanha se a gaveta estiver aberta. */
    fun canalMudou(canal: Channel?) {
        tocando = canal?.name
        if (aberta) adaptador.notifyDataSetChanged()
    }

    private fun nomesDasCategorias(canais: List<Channel>): List<String> = buildList {
        add(TODOS)
        if (canais.any { Favorites.contains(it.name) }) add(Categorias.FAVORITOS)
        canais.map { Categorias.de(it) }.distinct().forEach { add(it) }
    }

    private fun canaisDa(cat: String, canais: List<Channel>): List<Channel> = when (cat) {
        TODOS -> canais
        Categorias.FAVORITOS -> canais.filter { Favorites.contains(it.name) }
        else -> canais.filter { Categorias.de(it) == cat }
    }

    private fun montarPilulas() {
        pilulas.removeAllViews()
        val nomes = nomesDasCategorias(todos())
        if (categoria !in nomes) categoria = TODOS
        for (nome in nomes) {
            val escolhida = nome == categoria
            pilulas.addView(Ui.texto(contexto, 14f, if (escolhida) Ui.FUNDO else Ui.TEXTO, negrito = escolhida).apply {
                text = if (nome == TODOS) contexto.getString(R.string.celular_todos) else nome
                background = Ui.fundo(if (escolhida) Ui.ACENTO else Ui.CARTAO_CLARO, 18f, contexto)
                setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
                Ui.tocavel(this)
                setOnClickListener {
                    categoria = nome
                    montarPilulas()
                    mostrarCategoria(rolarAteAtual = false)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        }
    }

    private fun mostrarCategoria(rolarAteAtual: Boolean) {
        adaptador.itens = canaisDa(categoria, todos())
        adaptador.notifyDataSetChanged()
        val i = adaptador.itens.indexOfFirst { it.name == tocando }
        (lista.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(if (rolarAteAtual && i >= 0) i else 0, dp(80f))
    }

    private inner class Adaptador : RecyclerView.Adapter<Adaptador.Linha>() {
        var itens: List<Channel> = emptyList()

        inner class Linha(v: LinearLayout) : RecyclerView.ViewHolder(v) {
            val logo: ImageView = v.findViewWithTag("logo")
            val inicial: TextView = v.findViewWithTag("inicial")
            val numero: TextView = v.findViewWithTag("numero")
            val nome: TextView = v.findViewWithTag("nome")
            val agora: TextView = v.findViewWithTag("agora")
        }

        override fun onCreateViewHolder(pai: ViewGroup, tipo: Int): Linha {
            val c = pai.context
            val linha = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                Ui.tocavel(this)
            }
            val caixa = FrameLayout(c).apply { background = Ui.fundo(Ui.CARTAO_CLARO, 10f, c) }
            caixa.addView(Ui.texto(c, 18f, Ui.SECUNDARIO, negrito = true).apply { tag = "inicial"; gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            caixa.addView(ImageView(c).apply { tag = "logo"; scaleType = ImageView.ScaleType.FIT_CENTER; val p = dp(4f); setPadding(p, p, p, p) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            linha.addView(caixa, LinearLayout.LayoutParams(dp(56f), dp(42f)))
            val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12f), 0, 0, 0) }
            val cima = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            cima.addView(Ui.texto(c, 12f, Ui.ACENTO, negrito = true).apply { tag = "numero"; setPadding(0, 0, dp(6f), 0) })
            cima.addView(Ui.texto(c, 15f, negrito = true).apply { tag = "nome"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
            textos.addView(cima)
            textos.addView(Ui.texto(c, 12.5f, Ui.SECUNDARIO).apply { tag = "agora"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
            linha.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return Linha(linha)
        }

        override fun onBindViewHolder(h: Linha, pos: Int) {
            val canal = itens[pos]
            val atual = canal.name == tocando
            h.itemView.background = if (atual) Ui.fundo(Ui.ACENTO_SUAVE, 0f, contexto) else null
            h.nome.text = canal.name
            h.nome.setTextColor(if (atual) Ui.ACENTO else Ui.TEXTO)
            h.numero.text = numero(canal)?.toString().orEmpty()
            h.inicial.text = canal.name.trim().take(1).uppercase()
            h.inicial.visibility = View.VISIBLE
            val logo = canal.logo
            if (logo.isNullOrBlank()) h.logo.setImageDrawable(null)
            else h.logo.load(logo) { listener(onSuccess = { _, _ -> h.inicial.visibility = View.INVISIBLE }) }
            h.agora.text = Epg.nowNext(canal.name)?.first?.title ?: Categorias.de(canal)
            h.itemView.setOnClickListener {
                aoEscolher(itens, pos)
                tocando = canal.name
                notifyDataSetChanged()
                fechar()
            }
        }

        override fun getItemCount() = itens.size
    }

    companion object {
        const val TODOS = "\u0000todos"
    }
}
