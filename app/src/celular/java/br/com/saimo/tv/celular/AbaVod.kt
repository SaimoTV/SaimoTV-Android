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
import br.com.saimo.tv.PaginaActivity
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
/** On Demand, como no TV Box: filmes e séries juntos, as categorias logo no topo. */
internal class AbaVod(private val tela: AppCompatActivity) {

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
            val destaques = Destaques.filas(tela)
            // O destaque do topo, como na TV Box: os primeiros títulos em alta, largos.
            destaques.asSequence().map { f -> f.itens.filter { it.capa.isNotEmpty() } }.firstOrNull { it.size >= 3 }?.take(8)?.let { topo ->
                lista += Fileira("", topo.map { i ->
                    Poster(Alvo(i.titulo, i.serie, i.letra, i.ano, if (i.daColecao) i.colecao else ""), i.capa,
                        titulo = Generos.semAno(i.titulo), detalhe = i.ano.ifBlank { null })
                }, heroi = true)
            }
            // As categorias do TV Box (On Demand): cartões coloridos com capas.
            lista += Fileira(tela.getString(R.string.ondemand_categorias), emptyList(), categorias = categorias(destaques))
            continuar()?.let { lista += it }
            for (f in destaques) {
                val itens = f.itens
                if (itens.size < 3) continue
                lista += Fileira(f.titulo, itens.map { i ->
                    Poster(Alvo(i.titulo, i.serie, i.letra, i.ano, if (i.daColecao) i.colecao else ""), i.capa,
                        titulo = i.titulo, detalhe = i.ano.ifBlank { null })
                })
            }
            // Como a página da TV Box: lançamentos e uma fileira por gênero (com "Ver tudo"), do acervo inteiro.
            lista += lancamentosEGeneros()
            if (AddonsStore.temCatalogoAtivo()) {
                for (f in AddonsService.carregarFilasCatalogo(tela, filtroSerie = null)) {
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

    private suspend fun categorias(destaques: List<Destaques.Fila>): List<Categoria> {
        val c = tela
        val todos = destaques.flatMap { it.itens }.filter { it.capa.isNotEmpty() }
        fun capas(f: (Destaques.Item) -> Boolean) = todos.filter(f).map { it.capa }.distinct().take(3)
        val entradas = Vod.entradas(c)
        fun conta(cat: String) = entradas.count { CategoriasVod.tem(it.achado.titulo, it.serie, cat) }
        val novelinhas = runCatching { br.com.saimo.tv.Novelinhas.carregar(c) }.getOrDefault(emptyList())
        val on = { cat: br.com.saimo.tv.OnDemandFiltro.Cat -> br.com.saimo.tv.OnDemandFiltro.visivel(c, cat) }
        return listOfNotNull(
            Categoria(c.getString(R.string.vod_filmes), R.drawable.ic_movie, 0xFF4FE3D0.toInt(), capas { !it.serie }) { PaginaActivity.abrir(c, GradeActivity.FILMES) }.takeIf { on(br.com.saimo.tv.OnDemandFiltro.Cat.FILMES) },
            Categoria(c.getString(R.string.vod_series), R.drawable.ic_episodes, 0xFF7AA2FF.toInt(), capas { it.serie && !it.daColecao }) { PaginaActivity.abrir(c, GradeActivity.SERIES) }.takeIf { on(br.com.saimo.tv.OnDemandFiltro.Cat.SERIES) },
            Categoria(c.getString(R.string.vod_animes), R.drawable.ic_auto_awesome, 0xFFFFB454.toInt(), capas { it.tipo == 'a' }) { PaginaActivity.abrir(c, GradeActivity.ANIMES) }.takeIf { on(br.com.saimo.tv.OnDemandFiltro.Cat.ANIMES) },
            Categoria(c.getString(R.string.vod_doramas), R.drawable.ic_favorite, 0xFFFF7EB6.toInt(), capas { it.tipo == 'd' }) { PaginaActivity.abrir(c, GradeActivity.DORAMAS) }.takeIf { on(br.com.saimo.tv.OnDemandFiltro.Cat.DORAMAS) },
            Categoria(c.getString(R.string.vod_novelas), R.drawable.ic_theater_comedy, 0xFFC792EA.toInt(),
                capas { CategoriasVod.tem(it.titulo, it.serie, CategoriasVod.NOVELA) }).takeIf { conta(CategoriasVod.NOVELA) > 0 }?.copy(aoTocar = { PaginaActivity.abrir(c, GradeActivity.NOVELAS) }),
            Categoria(c.getString(R.string.vod_novelinhas), R.drawable.ic_celular_em_pe, 0xFFFF7EB6.toInt(),
                novelinhas.take(3).map { it.capa }) { br.com.saimo.tv.NovelinhasActivity.abrir(c) }.takeIf { novelinhas.isNotEmpty() },
            Categoria(c.getString(R.string.vod_kids), R.drawable.ic_child_care, 0xFF7EE787.toInt(),
                capas { CategoriasVod.tem(it.titulo, it.serie, CategoriasVod.KIDS) }).takeIf { conta(CategoriasVod.KIDS) > 0 }?.copy(aoTocar = { PaginaActivity.abrir(c, GradeActivity.KIDS) }),
            Categoria(c.getString(R.string.vod_favoritos), R.drawable.ic_star, 0xFFFBBF24.toInt(), emptyList()) { GradeActivity.abrir(c, GradeActivity.FAVORITOS) },
        )
    }

    private data class Candidato(val alvo: Alvo, val ano: Int, val capa: String, val generos: Int)

    private suspend fun lancamentosEGeneros(): List<Fileira> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val anoMax = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1
        val anoRegex = Regex("\\((\\d{4})\\)")
        val candidatos = Vod.entradas(tela).asSequence().mapNotNull { e ->
            val a = e.achado
            val capa = Generos.capa(a.titulo, a.serie) ?: return@mapNotNull null
            val ano = (a.ano.toIntOrNull() ?: anoRegex.find(a.titulo)?.groupValues?.get(1)?.toIntOrNull() ?: 0).takeIf { it in 1900..anoMax } ?: 0
            Candidato(Alvo(a.titulo, a.serie, a.letra, a.ano), ano, capa, Generos.bits(a.titulo, a.serie))
        }.toList()
        fun poster(c: Candidato) = Poster(c.alvo, c.capa, titulo = Generos.semAno(c.alvo.titulo), detalhe = c.ano.takeIf { it > 0 }?.toString())
        val saida = mutableListOf<Fileira>()
        val esteAno = anoMax - 1
        for (serie in listOf(false, true)) {
            candidatos.filter { it.alvo.serie == serie && it.ano >= esteAno - 1 }.sortedByDescending { it.ano }.take(30).takeIf { it.size >= 4 }?.let {
                saida += Fileira(tela.getString(if (serie) R.string.celular_series_novas else R.string.celular_filmes_novos), it.map(::poster),
                    acaoTitulo = { GradeActivity.abrir(tela, if (serie) GradeActivity.SERIES else GradeActivity.FILMES) })
            }
        }
        val tipo = GradeActivity.FILMES
        val generos = Generos.todos.sortedBy { g -> br.com.saimo.tv.PaginaActivity.ORDEM_GENEROS.indexOf(g).let { if (it < 0) 99 else it } }
        for (g in generos) {
            val bit = Generos.bit(g)
            val itens = candidatos.filter { !it.alvo.serie && it.generos and bit != 0 }.sortedByDescending { it.ano }.take(25)
            if (itens.size < 6) continue
            saida += Fileira(tela.getString(R.string.ondemand_genero_filmes, g.lowercase(java.util.Locale.ROOT)), itens.map(::poster), acaoTitulo = { GradeActivity.abrir(tela, tipo, g) })
        }
        saida
    }

    private fun continuar(): Fileira? {
        val itens = Progresso.emAndamento(tela).mapNotNull { a ->
            val e = a.endereco ?: return@mapNotNull null
            if (a.terminado && !e.serie) return@mapNotNull null
            Poster(e.alvo, "", titulo = Generos.semAno(a.nome), detalhe = if (e.serie) a.rotulo.substringAfter(" · ", "") else null,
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
            text = c.getString(R.string.menu_on_demand)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topo.addView(BotaoApoie.criar(c))
        topo.addView(botaoRedondo(R.drawable.ic_search, c.getString(R.string.celular_buscar)) { BuscaActivity.abrir(c) })
        raiz.addView(topo)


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
