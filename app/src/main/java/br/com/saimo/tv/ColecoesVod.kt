package br.com.saimo.tv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coleções do acervo: franquias (Marvel, DC, Star Wars...), estúdios e canais
 * (Pixar, Netflix, HBO...) e temas. Vem de `colecoes.txt` (gerar_colecoes.py,
 * do TMDB): "filtro<TAB>id<TAB>grupo<TAB>rótulo" e depois "tipo<TAB>título<TAB>ids".
 */
object ColecoesVod {
    data class Filtro(val id: String, val grupo: String, val rotulo: String)

    var filtros: List<Filtro> = emptyList()
        private set
    private var filmes: HashMap<String, List<String>> = HashMap()
    private var series: HashMap<String, List<String>> = HashMap()

    val prontas: Boolean get() = filtros.isNotEmpty()

    fun tem(titulo: String, serie: Boolean, id: String): Boolean = id in ids(titulo, serie)

    /** As coleções de um título, numa consulta só (contar com [tem] coleção por coleção trava a TV Box). */
    fun ids(titulo: String, serie: Boolean): List<String> {
        val mapa = if (serie) series else filmes
        return mapa[titulo] ?: mapa[Generos.semAno(titulo)] ?: emptyList()
    }

    fun rotulo(id: String?): String? = filtros.firstOrNull { it.id == id }?.rotulo

    /** Uma coleção com títulos no acervo: quantos e as capas dos mais populares. */
    class Resumo(val filtro: Filtro, val quantos: Int, val capas: List<String>)

    /**
     * As coleções com pelo menos 4 títulos (com capa) do acervo, na ordem do
     * arquivo (franquias, estúdios e canais, temas). [serie] nulo = filmes e séries.
     */
    suspend fun resumos(context: Context, serie: Boolean?, capasPorColecao: Int = 4): List<Resumo> {
        carregar(context)
        if (!prontas) return emptyList()
        InfoDosTitulos.carregar(context)
        val entradas = Vod.entradas(context)
        return withContext(Dispatchers.Default) {
            val conta = HashMap<String, Int>()
            val capas = HashMap<String, MutableList<Pair<Int, String>>>()
            for (e in entradas) {
                if (serie != null && e.serie != serie) continue
                val a = e.achado
                val ids = ids(a.titulo, a.serie)
                if (ids.isEmpty()) continue
                val capa = Generos.capa(a.titulo, a.serie) ?: continue
                val pop = InfoDosTitulos.de(a.titulo, a.serie)?.popularidade ?: 0
                for (id in ids) {
                    conta[id] = (conta[id] ?: 0) + 1
                    capas.getOrPut(id) { mutableListOf() } += pop to capa
                }
            }
            filtros.filter { (conta[it.id] ?: 0) >= 4 }.map { f ->
                Resumo(f, conta[f.id] ?: 0, capas[f.id].orEmpty().sortedByDescending { it.first }
                    .map { it.second }.distinct().take(capasPorColecao))
            }
        }
    }

    /** Cor do cartão de cada grupo no On Demand. */
    fun cor(grupo: String): Int = when (grupo) {
        "Franquias" -> 0xFFFF6B6B.toInt()
        "Estúdios e canais" -> 0xFF7AA2FF.toInt()
        else -> 0xFFFFB454.toInt()
    }

    fun icone(grupo: String): Int = when (grupo) {
        "Franquias" -> R.drawable.ic_star
        "Estúdios e canais" -> R.drawable.ic_movie
        else -> R.drawable.ic_auto_awesome
    }

    suspend fun carregar(context: Context) = withContext(Dispatchers.IO) {
        if (prontas) return@withContext
        val texto = Vod.texto(context, "colecoes.txt") ?: return@withContext
        val lista = mutableListOf<Filtro>()
        val f = HashMap<String, List<String>>(4_000)
        val s = HashMap<String, List<String>>(4_000)
        for (linha in texto.lineSequence()) {
            if (linha.isEmpty() || linha[0] == '#') continue
            val c = linha.split('\t')
            if (c[0] == "filtro" && c.size >= 4) { lista += Filtro(c[1], c[2], c[3].trim()); continue }
            if (c.size < 3) continue
            val ids = c[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (ids.isEmpty()) continue
            if (c[0] == "s") s[c[1]] = ids else if (c[0] == "f") f[c[1]] = ids
        }
        filmes = f
        series = s
        filtros = lista
    }
}
