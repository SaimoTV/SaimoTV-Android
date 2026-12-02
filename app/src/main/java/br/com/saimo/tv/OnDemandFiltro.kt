package br.com.saimo.tv

import android.content.Context
import java.util.concurrent.atomic.AtomicInteger

/**
 * O que a pessoa quer ver no On Demand: Filmes, Séries, Animes, Doramas,
 * Novelas, Novelinhas e Kids, cada um ligado ou desligado (Ajustes > Listas e
 * conteúdo > O que mostrar). Vale por perfil, e o que está desligado some de
 * tudo: categorias, fileiras, grades, a busca e o carro.
 *
 * Como o filtro do Kids ([Kids.filtrar]), mora na leitura do acervo
 * ([Vod], [Destaques], [Progresso]): quem lê já recebe a lista limpa.
 * Um título vale pela categoria mais específica dele: coleção (anime, dorama),
 * depois Novelas, depois Kids, e só então Filme ou Série.
 */
object OnDemandFiltro {

    enum class Cat(val chave: String, val rotulo: Int) {
        FILMES("filmes", R.string.vod_filmes),
        SERIES("series", R.string.vod_series),
        ANIMES("animes", R.string.vod_animes),
        DORAMAS("doramas", R.string.vod_doramas),
        NOVELAS("novelas", R.string.vod_novelas),
        NOVELINHAS("novelinhas", R.string.vod_novelinhas),
        KIDS("kids", R.string.vod_kids),
    }

    /**
     * Eventos (os jogos): também dá para esconder. Desligado, some da aba TV, do
     * Mais, da busca do carro e da lista do Android Auto. Vale por perfil.
     */
    // Versão da Google Play: sem Eventos (escudos e jogos de terceiros).
    fun eventosVisiveis(context: Context): Boolean = !BuildConfig.LOJA && prefs(context).getBoolean("eventos", true)

    fun definirEventos(context: Context, ligado: Boolean) {
        prefs(context).edit().putBoolean("eventos", ligado).apply()
        versao.incrementAndGet()
    }

    /** Sobe a cada mudança: quem guarda lista já filtrada sabe quando refazer. */
    val versao = AtomicInteger(0)

    private fun prefs(context: Context) = Perfis.prefs(context, "ondemand")

    fun visivel(context: Context, cat: Cat): Boolean = prefs(context).getBoolean(cat.chave, true)

    fun definir(context: Context, cat: Cat, ligado: Boolean) {
        prefs(context).edit().putBoolean(cat.chave, ligado).apply()
        versao.incrementAndGet()
    }

    /** Quantas das sete estão ligadas (o resumo dos Ajustes). */
    fun ligadas(context: Context): List<Cat> = Cat.values().filter { visivel(context, it) }

    fun tudoLigado(context: Context) = Cat.values().all { visivel(context, it) }

    /** Tudo ligado, incluindo os Eventos (o resumo dos Ajustes). */
    fun tudoLigadoComEventos(context: Context) = tudoLigado(context) && eventosVisiveis(context)

    /** A categoria do título (a mais específica). */
    fun categoriaDe(titulo: String, serie: Boolean, colecao: String = ""): Cat = when {
        colecao == "animes" -> Cat.ANIMES
        colecao == "doramas" -> Cat.DORAMAS
        CategoriasVod.tem(titulo, serie, CategoriasVod.NOVELA) -> Cat.NOVELAS
        CategoriasVod.tem(titulo, serie, CategoriasVod.KIDS) -> Cat.KIDS
        serie -> Cat.SERIES
        else -> Cat.FILMES
    }

    fun permite(context: Context, titulo: String, serie: Boolean, colecao: String = ""): Boolean =
        visivel(context, categoriaDe(titulo, serie, colecao))

    /** Tudo ligado devolve como veio; senão, só o que a pessoa quer ver. */
    suspend fun <T> filtrar(context: Context, itens: List<T>, titulo: (T) -> String, serie: (T) -> Boolean?, colecao: (T) -> String = { "" }): List<T> {
        if (tudoLigado(context)) return itens
        CategoriasVod.carregar(context)
        return itens.filter { t ->
            val s = serie(t)
            val nome = titulo(t)
            if (s == null) permite(context, nome, true, colecao(t)) || permite(context, nome, false, colecao(t))
            else permite(context, nome, s, colecao(t))
        }
    }
}
