package br.com.saimo.tv

import android.content.Context

/**
 * Filmes e séries marcados como favoritos.
 *
 * Guarda o tipo e a letra junto com o nome porque é assim que o acervo é
 * fatiado: com a letra na mão, abrir um favorito custa o mesmo pedaço de
 * catálogo que abrir o título pela navegação normal, sem varrer o acervo
 * inteiro atrás dele.
 *
 * A ordem importa — o que foi marcado por último aparece em cima —, e por isso
 * a lista é gravada como texto e não como conjunto: `StringSet` não guarda ordem.
 */
object VodFavoritos {

    private const val ARQUIVO = "vodfav"
    private const val CHAVE = "lista"

    data class Item(
        val titulo: String,
        val serie: Boolean,
        val letra: String,
        val ano: String = "",
        /** Id do TMDB: não muda quando a fonte, a letra ou a grafia mudam. */
        val tmdb: Int = 0,
    ) {
        val nomeCompleto: String
            get() = if (ano.isBlank()) titulo else "$titulo ($ano)"
    }

    @Volatile
    private var cache: MutableList<Item>? = null

    private fun carregar(context: Context): MutableList<Item> {
        cache?.let { return it }
        val texto = Perfis.prefs(context, ARQUIVO)
            .getString(CHAVE, "").orEmpty()
        val out = texto.lineSequence().mapNotNull { linha ->
            val campos = linha.split("\t")
            if (campos.size < 3 || campos[2].isBlank()) null
            else Item(campos[2], campos[0] == "s", campos[1], campos.getOrNull(3).orEmpty(), campos.getOrNull(4)?.toIntOrNull() ?: 0)
        }.toMutableList()
        cache = out
        return out
    }

    fun lista(context: Context): List<Item> = carregar(context).toList()

    /**
     * Os favoritos com o nome e o tipo que o acervo usa. O que veio de outro
     * aparelho pode ter o ano no nome ("Como Eu Conheci Sua Mãe (2005)") ou o
     * tipo trocado (série como filme): assim a ficha não achava o título,
     * embora a busca achasse. Só troca quando é inequívoco.
     */
    suspend fun casar(context: Context, favs: List<Item>): List<Item> {
        val todas = Vod.entradas(context)
        if (todas.isEmpty()) return favs
        val porNome = todas.groupBy { Vod.normalizar(Generos.semAno(it.achado.titulo)) }
        return favs.map { f ->
            val candidatos = porNome[Vod.normalizar(Generos.semAno(f.titulo))].orEmpty()
            val anoDoFav = f.ano.ifBlank { Regex("\\((\\d{4})\\)\\s*$").find(f.titulo)?.groupValues?.get(1).orEmpty() }
            fun escolher(lista: List<Vod.Entrada>) =
                lista.firstOrNull { Vod.normalizar(it.achado.titulo) == Vod.normalizar(f.titulo) }
                    ?: lista.firstOrNull { anoDoFav.isNotBlank() && it.achado.ano == anoDoFav }
                    ?: lista.singleOrNull()
            val porId = if (f.tmdb > 0) todas.firstOrNull { it.serie == f.serie && Generos.id(it.achado.titulo, it.serie) == f.tmdb } else null
            val melhor = porId ?: escolher(candidatos.filter { it.serie == f.serie })
                ?: escolher(candidatos.filter { it.serie != f.serie })
            if (melhor != null) Item(melhor.achado.titulo, melhor.serie, melhor.achado.letra, melhor.achado.ano, f.tmdb) else f
        }.distinctBy { Triple(it.serie, it.titulo, it.ano) }
    }

    /** Troca de perfil: a lista guardada na memória era do anterior. */
    fun esquecer() { cache = null }

    fun contem(context: Context, titulo: String, serie: Boolean, ano: String = ""): Boolean =
        carregar(context).any { it.titulo == titulo && it.serie == serie && it.ano == ano }

    /** Marca ou desmarca. Devolve o estado novo. */
    fun alternar(context: Context, item: Item): Boolean {
        val atual = carregar(context)
        val fora = atual.removeAll {
            it.titulo == item.titulo && it.serie == item.serie && it.ano == item.ano
        }
        if (!fora) atual.add(0, if (item.tmdb > 0) item else item.copy(tmdb = Generos.id(item.nomeCompleto, item.serie) ?: Generos.id(item.titulo, item.serie) ?: 0))
        gravar(context, atual)
        Remocoes.anotarFavorito(context, item.serie, item.titulo, item.ano, removido = fora)
        Connect.avisarMudancaLocal(context, 1000)
        return !fora
    }

    private fun gravar(context: Context, itens: List<Item>) {
        val texto = itens.joinToString("\n") {
            "${if (it.serie) "s" else "f"}\t${it.letra}\t${it.titulo}\t${it.ano}\t${it.tmdb.takeIf { id -> id > 0 } ?: ""}"
        }
        Perfis.prefs(context, ARQUIVO)
            .edit().putString(CHAVE, texto).apply()
    }
}
