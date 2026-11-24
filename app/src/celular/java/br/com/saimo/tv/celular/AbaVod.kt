package br.com.saimo.tv.celular

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.saimo.tv.Alvo
import br.com.saimo.tv.AddonsService
import br.com.saimo.tv.AddonsStore
import br.com.saimo.tv.BuscaActivity
import br.com.saimo.tv.CategoriasVod
import br.com.saimo.tv.Destaques
import br.com.saimo.tv.Enderecos
import br.com.saimo.tv.Generos
import br.com.saimo.tv.GradeActivity
import br.com.saimo.tv.Progresso
import br.com.saimo.tv.R
import br.com.saimo.tv.SemListaActivity
import br.com.saimo.tv.Vod
import br.com.saimo.tv.semDerrubar
import kotlinx.coroutines.launch

/**
 * Filmes ou séries no celular: o que está em andamento, as fileiras do
 * catálogo (as mesmas do TV Box), os catálogos dos addons e atalhos para o
 * acervo inteiro de A a Z, animes, doramas, novelas e kids.
 */
@UnstableApi
internal class AbaVod(private val tela: AppCompatActivity, private val serie: Boolean) {

    private val fileiras = FileirasAdapter(tela.lifecycleScope) { tela.abrirFicha(it.alvo) }
    private lateinit var carregando: ProgressBar
    private lateinit var vazio: LinearLayout
    private var montada = false

    val vista: View by lazy { montarVista() }

    /** Aba aberta: monta na primeira vez; nas outras, refaz só o "continuar". */
    fun aoAbrir() {
        if (!montada) { montada = true; carregar() } else carregar(rapido = true)
    }

    private fun carregar(rapido: Boolean = false) {
        tela.lifecycleScope.launch(semDerrubar) {
            if (!rapido) carregando.visibility = View.VISIBLE
            Generos.carregar(tela)
            CategoriasVod.carregar(tela)
            val lista = mutableListOf<Fileira>()
            continuar()?.let { lista += it }
            val destaques = Destaques.filas(tela)
            for (f in destaques) {
                val itens = f.itens.filter { it.serie == serie }
                if (itens.size < 3) continue
                lista += Fileira(f.titulo, itens.map { i ->
                    Poster(Alvo(i.titulo, i.serie, i.letra, i.ano, if (i.daColecao) i.colecao else ""), i.capa,
                        titulo = i.titulo, detalhe = i.ano.ifBlank { null })
                })
            }
            if (AddonsStore.temCatalogoAtivo()) {
                for (f in AddonsService.carregarFilasCatalogo(tela, filtroSerie = serie)) {
                    val itens = f.cartoes.mapNotNull { c ->
                        val alvo = c.alvo ?: return@mapNotNull null
                        Poster(alvo, c.capa, titulo = c.titulo)
                    }
                    if (itens.isNotEmpty()) lista += Fileira(f.titulo, itens)
                }
            }
            carregando.visibility = View.GONE
            val semNada = lista.isEmpty() && destaques.isEmpty() && Vod.entradas(tela).isEmpty() && !AddonsStore.temAtivo()
            vazio.visibility = if (semNada) View.VISIBLE else View.GONE
            fileiras.mostrar(lista)
        }
    }

    private fun continuar(): Fileira? {
        val itens = Progresso.emAndamento(tela).mapNotNull { a ->
            val e = a.endereco ?: return@mapNotNull null
            if (e.serie != serie || a.terminado && !serie) return@mapNotNull null
            Poster(e.alvo, "", titulo = Generos.semAno(a.nome), detalhe = if (serie) a.rotulo.substringAfter(" · ", "") else null,
                progresso = a.fracao.takeIf { it > 0f })
        }.take(20)
        return if (itens.isEmpty()) null else Fileira(tela.getString(R.string.celular_continuar), itens)
    }

    private fun montarVista(): View {
        val c = tela
        val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val topo = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 20f), Ui.dp(c, 14f), Ui.dp(c, 12f), Ui.dp(c, 4f))
        }
        topo.addView(Ui.texto(c, 26f, negrito = true).apply {
            text = c.getString(if (serie) R.string.vod_series else R.string.vod_filmes)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topo.addView(botaoRedondo(R.drawable.ic_search, c.getString(R.string.celular_buscar)) { BuscaActivity.abrir(c) })
        raiz.addView(topo)

        // Atalhos para o acervo inteiro.
        val atalhos = buildList {
            add(c.getString(R.string.celular_todos_az) to if (serie) GradeActivity.SERIES else GradeActivity.FILMES)
            if (serie) {
                add(c.getString(R.string.celular_animes) to GradeActivity.ANIMES)
                add(c.getString(R.string.celular_doramas) to GradeActivity.DORAMAS)
                add(c.getString(R.string.celular_novelas) to GradeActivity.NOVELAS)
            }
            add(c.getString(R.string.celular_kids) to GradeActivity.KIDS)
        }
        val pilulas = RecyclerView(c).apply {
            layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false)
            clipToPadding = false
            setPadding(Ui.dp(c, 12f), Ui.dp(c, 4f), Ui.dp(c, 12f), Ui.dp(c, 4f))
            adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(
                    Ui.texto(c, 14f, negrito = true).apply {
                        background = Ui.fundo(Ui.CARTAO, 20f, c)
                        setPadding(Ui.dp(c, 16f), Ui.dp(c, 9f), Ui.dp(c, 16f), Ui.dp(c, 9f))
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = Ui.dp(c, 4f); marginEnd = Ui.dp(c, 4f)
                        }
                        Ui.tocavel(this)
                    }) {}
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    val (nome, tipo) = atalhos[position]
                    (holder.itemView as TextView).text = nome
                    holder.itemView.setOnClickListener { GradeActivity.abrir(c, tipo) }
                }
                override fun getItemCount() = atalhos.size
            }
        }
        raiz.addView(pilulas)

        val miolo = FrameLayout(c)
        miolo.addView(RecyclerView(c).apply {
            layoutManager = LinearLayoutManager(c)
            adapter = fileiras
            clipToPadding = false
            setPadding(0, 0, 0, Ui.dp(c, 12f))
        })
        carregando = ProgressBar(c).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO); visibility = View.GONE }
        miolo.addView(carregando, FrameLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 40f), Gravity.CENTER))
        vazio = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            setPadding(Ui.dp(c, 32f), 0, Ui.dp(c, 32f), 0)
            addView(ImageView(c).apply { setImageResource(R.drawable.ic_movie); imageTintList = Ui.tingir(Ui.SECUNDARIO) },
                LinearLayout.LayoutParams(Ui.dp(c, 56f), Ui.dp(c, 56f)))
            addView(Ui.texto(c, 15f, Ui.SECUNDARIO).apply {
                text = c.getString(if (Enderecos.filmes == null) R.string.vazio_filmes else R.string.vazio_falhou)
                gravity = Gravity.CENTER; setPadding(0, Ui.dp(c, 12f), 0, 0)
            })
            addView(Ui.texto(c, 16f, Ui.FUNDO, negrito = true).apply {
                text = c.getString(R.string.celular_adicionar_lista); gravity = Gravity.CENTER
                background = Ui.fundo(Ui.ACENTO, 24f, c)
                setPadding(Ui.dp(c, 28f), Ui.dp(c, 14f), Ui.dp(c, 28f), Ui.dp(c, 14f))
                Ui.tocavel(this)
                setOnClickListener { c.startActivity(Intent(c, SemListaActivity::class.java)) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(c, 20f) })
        }
        miolo.addView(vazio, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        raiz.addView(miolo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return raiz
    }

    private fun botaoRedondo(icone: Int, descricao: String, aoTocar: () -> Unit) = ImageView(tela).apply {
        setImageResource(icone)
        imageTintList = Ui.tingir(Ui.TEXTO)
        contentDescription = descricao
        val p = Ui.dp(context, 10f)
        setPadding(p, p, p, p)
        background = Ui.fundo(Ui.CARTAO, 24f, context)
        Ui.tocavel(this)
        setOnClickListener { aoTocar() }
        layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 44f), Ui.dp(context, 44f)).apply { marginStart = Ui.dp(context, 8f) }
    }
}
