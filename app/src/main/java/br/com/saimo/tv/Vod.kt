package br.com.saimo.tv

import android.content.Context
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/// Versão (dublado/legendado) -> fontes em ordem de preferência. O mesmo filme
/// existe nas duas listas de origem, e em vez de aparecer duas vezes ele aparece
/// uma com as duas fontes.
data class Filme(val titulo: String, val fontes: Map<String, List<String>>)

data class Serie(
    val titulo: String, val ano: String, val pedaco: Int, val episodios: Int,
    /** De que acervo veio: nulo o publicado; o caminho da pasta, o de uma lista do usuário. */
    val origem: String? = null,
) {
    val nomeCompleto: String
        get() = if (ano.isBlank()) titulo else "$titulo ($ano)"
}

data class Episodio(
    val temporada: Int,
    val numero: Int,
    val versao: String,
    val urls: List<String>,
)

data class SerieColecao(
    val titulo: String,
    val ano: String,
    val tmdbId: String,
    val episodios: List<Episodio>,
) {
    val nomeCompleto: String
        get() = if (ano.isBlank()) titulo else "$titulo ($ano)"
}

/**
 * Filmes e séries, baixados por pedaço conforme a pessoa navega.
 *
 * A lista de origem tem 30 MB e 300 mil linhas, o que nenhum TV Box abre. Ela é
 * pré-digerida num catálogo fatiado por letra, e as séries ainda em pedaços
 * dentro da letra, de modo que nenhum download passa de uns 100 KB. Como a tela
 * também navega por letra, o download acompanha o dedo em vez de contrariá-lo.
 */
@UnstableApi
object Vod {

    /// Endereço-base da lista de filmes; nulo sem endereço (nenhum pedido sai).
    internal val BASE: String? get() = Enderecos.filmes

    /** Letra -> quantos filmes, séries e reservados começam com ela. */
    data class Gaveta(val letra: String, val filmes: Int, val series: Int, val reservados: Int)

    @Volatile
    private var bases: List<String> = emptyList()

    /// Endereço -> qualidade anunciada na lista de origem ("4k", "fhd", "hd"…), de `marcas.txt`.
    /// Igual ao Mac: a fonte 4K vai primeiro e ganha o selo "4K" na escolha de fontes.
    @Volatile private var qualidades: Map<String, String> = emptyMap()

    /** A qualidade anunciada de uma fonte (ex.: "4k"), ou nulo. */
    fun qualidade(url: String): String? = qualidades[url]

    /** Selo legível da qualidade: "4K", "Full HD", "HD", "SD" (igual em todos os apps). */
    fun seloDaQualidade(url: String): String? = when (qualidades[url]) {
        "4k", "uhd" -> "4K"
        "fhd" -> "Full HD"
        "hd" -> "HD"
        "sd" -> "SD"
        "hdr" -> "HDR"
        else -> null
    }

    /** Ordem de preferência, a mesma do Mac: 4K, FHD/HDR, sem marca (costuma ser 1080p), HD, SD. */
    fun posicaoDaQualidade(q: String?): Int = when (q) {
        "4k", "uhd" -> 0
        "fhd", "hdr" -> 1
        "hd" -> 3
        "sd" -> 4
        else -> 2
    }

    /** As fontes de uma versão na ordem de todos os apps: a de maior resolução primeiro. */
    fun ordenarPorQualidade(urls: List<String>): List<String> =
        if (qualidades.isEmpty()) urls else urls.sortedBy { posicaoDaQualidade(qualidades[it]) }

    private suspend fun lerMarcas(context: Context) {
        if (qualidades.isNotEmpty()) return
        val texto = arquivo(context, "marcas.txt") ?: return
        val lidas = HashMap<String, String>()
        for (linha in texto.lineSequence()) {
            val campos = linha.split("\t")
            if (campos.size != 2) continue
            val endereco = montar(campos[0])
            if (endereco.isNotEmpty()) lidas[endereco] = campos[1].trim().lowercase()
        }
        qualidades = lidas
    }

    /**
     * Sobe quando o formato do catálogo muda.
     *
     * O cache é por arquivo e sobrevive à atualização do app, então um catálogo
     * gravado por uma versão antiga continua sendo lido pela nova — foi assim
     * que um índice sem as linhas `base:` deixou todo filme com endereço
     * quebrado. Guardar a versão junto e limpar a pasta quando ela muda evita
     * que o formato velho envenene o novo.
     */
    private const val VERSAO_CACHE = "5"

    /** Há filmes e séries: o acervo publicado ou o de alguma lista do usuário. */
    fun temAcervo(): Boolean = BASE != null || MinhasListas.acervosAtivos().isNotEmpty()

    /** O publicado (nulo) e o de cada lista ativa. */
    private fun origens(): List<File?> = listOf<File?>(null) + MinhasListas.acervosAtivos()

    /** "saimo" para o acervo publicado; "lista:<id>" para a pasta "<id>-acervo" de uma lista. */
    fun chaveDaOrigem(pasta: File?): String = pasta?.let { "lista:" + it.name.removeSuffix("-acervo") } ?: "saimo"

    /** Um arquivo de acervo: o publicado (nulo) ou o de uma lista. */
    private suspend fun arquivoDe(context: Context, origem: File?, nome: String, fresco: Boolean = false): String? =
        if (origem == null) { if (BASE == null) null else arquivo(context, nome, fresco) }
        else withContext(Dispatchers.IO) { File(origem, AcervoLista.noDisco(nome)).takeIf { it.exists() }?.readText() }

    suspend fun indice(context: Context): List<Gaveta> {
        val gavetas = (if (BASE != null) indicePublicado(context) else emptyList()).toMutableList()
        for (pasta in MinhasListas.acervosAtivos()) {
            val texto = withContext(Dispatchers.IO) { runCatching { File(pasta, "indice.txt").readText() }.getOrNull() } ?: continue
            for (linha in texto.lineSequence()) {
                val campos = linha.split("\t")
                if (campos.size < 3 || campos[0].isBlank()) continue
                val f = campos[1].toIntOrNull() ?: 0
                val se = campos[2].toIntOrNull() ?: 0
                val i = gavetas.indexOfFirst { it.letra == campos[0] }
                if (i >= 0) gavetas[i] = gavetas[i].copy(filmes = gavetas[i].filmes + f, series = gavetas[i].series + se)
                else gavetas += Gaveta(campos[0], f, se, 0)
            }
        }
        return gavetas.sortedBy { if (it.letra == "#") "" else it.letra }
    }

    private suspend fun indicePublicado(context: Context): List<Gaveta> {
        conferirVersao(context)
        val texto = indiceAtual(context) ?: return emptyList()
        val out = mutableListOf<Gaveta>()
        val encontradas = mutableListOf<String>()
        for (linha in texto.lineSequence()) {
            when {
                linha.startsWith("base:") -> {
                    val partes = linha.removePrefix("base:").trim().split(" ", limit = 2)
                    if (partes.size == 2) encontradas += partes[1]
                }
                linha.isNotBlank() -> {
                    val campos = linha.split("\t")
                    if (campos.size >= 3) {
                        out += Gaveta(campos[0], campos[1].toIntOrNull() ?: 0,
                            campos[2].toIntOrNull() ?: 0,
                            campos.getOrNull(3)?.toIntOrNull() ?: 0)
                    }
                }
            }
        }
        if (encontradas.isNotEmpty()) {
            bases = encontradas
            conferirBases(context, encontradas)
            runCatching { lerMarcas(context) }
        }
        return out
    }

    /**
     * O índice, sempre da rede quando ela responde.
     *
     * Ele é o único arquivo que dá sentido aos outros: cada filme guarda o
     * número da base, não o endereço. Quando a lista de origens é regerada em
     * outra ordem, um índice velho em disco aponta cada filme para o servidor
     * errado e o catálogo inteiro passa a abrir em tela preta. É menos de um
     * kilobyte, então vale buscar de novo a cada abertura e deixar o disco só
     * como reserva para quando a rede falhar.
     */
    private suspend fun indiceAtual(context: Context): String? = withContext(Dispatchers.IO) {
        baixar(context, "indice.txt") ?: run {
            val local = File(File(context.filesDir, "vod"), "indice.txt")
            if (local.exists() && local.length() > 0) runCatching { Cofre.ler(local) }.getOrNull() else null
        }
    }

    /**
     * Apaga as fatias em disco quando as origens mudam.
     *
     * As fatias por letra só fazem sentido junto do índice que as gerou. Se as
     * bases mudaram, o que está guardado aponta para o lugar errado e precisa
     * ser baixado de novo — o índice em si fica, que acabou de chegar.
     */
    private fun conferirBases(context: Context, encontradas: List<String>) {
        val pasta = File(context.filesDir, "vod").apply { mkdirs() }
        val marca = File(pasta, "bases.txt")
        val atual = encontradas.joinToString("\n")
        val anterior = runCatching { marca.readText() }.getOrNull()
        runCatching { marca.writeText(atual) }
        if (anterior == null || anterior == atual) return
        val guardar = setOf("bases.txt", "versao.txt", "indice.txt")
        pasta.listFiles()?.forEach { if (it.name !in guardar) it.delete() }
    }

    private suspend fun filmesBruto(context: Context, letra: String, reservados: Boolean = false,
                       fresco: Boolean = false): List<Filme> {
        val prefixo = if (reservados) "reservado" else "filmes"
        // Os links vêm como "servidor:id"; sem a lista de servidores, montar
        // devolve vazio e o arquivo inteiro sumia (acontecia no Extras, que
        // abre sem passar pelo índice).
        if (bases.isEmpty() && BASE != null) indicePublicado(context)
        val nome = "$prefixo-${gaveta(letra)}.txt"
        // Os reservados são só do acervo publicado.
        val saida = ArrayList<Filme>()
        var varias = false
        for (origem in if (reservados) listOf(null) else origens()) {
            val texto = arquivoDe(context, origem, nome, fresco) ?: continue
            val lidos = filmesDoTexto(texto)
            if (saida.isEmpty()) { saida += lidos; continue }
            varias = true
            // O mesmo título em outro acervo: as fontes dele viram reserva.
            for (f in lidos) {
                val i = saida.indexOfFirst { it.titulo == f.titulo }
                if (i < 0) { saida += f; continue }
                val juntas = saida[i].fontes.toMutableMap()
                for ((v, urls) in f.fontes) juntas[v] = (juntas[v].orEmpty() + urls).distinct()
                saida[i] = saida[i].copy(fontes = juntas)
            }
        }
        if (varias) saida.sortBy { normalizar(it.titulo) }
        return saida
    }

    private fun filmesDoTexto(texto: String): List<Filme> =
        texto.lineSequence().mapNotNull { linha ->
            val campos = linha.split("\t")
            if (campos.size < 2 || campos[0].isBlank()) return@mapNotNull null
            val fontes = VodFormato.fontes(campos.drop(1), bases)
                .mapValues { (_, urls) -> ordenarPorQualidade(FontesDesativadas.peneirar(urls)) }
                .filterValues { it.isNotEmpty() }
            if (fontes.isEmpty()) null else Filme(campos[0], fontes)
        }.toList()

    private suspend fun seriesBruto(context: Context, letra: String, fresco: Boolean = false): List<Serie> {
        val saida = ArrayList<Serie>()
        for (origem in origens()) {
            val texto = arquivoDe(context, origem, "series-${gaveta(letra)}.txt", fresco) ?: continue
            texto.lineSequence().mapNotNullTo(saida) { linha ->
                val campos = linha.split("\t")
                if (campos.size < 4 || campos[0].isBlank()) return@mapNotNullTo null
                Serie(campos[0], campos[1], campos[2].toIntOrNull() ?: 0,
                    campos[3].toIntOrNull() ?: 0, origem?.path)
            }
        }
        return saida
    }

    data class Achado(
        val titulo: String,
        val serie: Boolean,
        val letra: String,
        val ano: String = "",
    ) {
        val nomeCompleto: String
            get() = if (ano.isBlank()) titulo else "$titulo ($ano)"
    }

    /**
     * Procura em todo o acervo.
     *
     * O índice traz só nome, tipo e letra — 780 KB para trinta mil títulos —
     * então dá para procurar no acervo inteiro sem baixar o acervo. Ele fica na
     * memória depois da primeira busca, que é quando a pessoa vai fazer a
     * segunda.
     */
    /**
     * Os nomes do acervo comum, para peneirar listas locais.
     *
     * Os extras ficam de fora do índice de busca de propósito — o que não
     * aparece sem o código também não pode aparecer numa busca comum. Quem
     * monta uma fileira a partir do que está gravado no aparelho, como o
     * "continue assistindo", precisa da mesma peneira: a tela inicial abre sem
     * código nenhum e não pode ser por onde um título reservado reaparece.
     */
    suspend fun nomesDoAcervo(context: Context): Set<String> =
        entradas(context).mapTo(HashSet()) { it.titulo }

    /**
     * O acervo inteiro de um tipo, sem passar por letra.
     *
     * O catálogo é publicado por letra porque nenhum TV Box abre um arquivo de
     * vinte megabytes — mas o índice de busca tem todos os nomes, e é dele que
     * sai a lista completa. Abrir um título continua indo ao arquivo da letra.
     */
    private suspend fun todosBruto(context: Context, serie: Boolean): List<Achado> =
        entradas(context).filter { it.serie == serie }.map { it.achado }

    /**
     * Uma linha do índice, já normalizada.
     *
     * Normalizar é o caro: acento, caixa e pontuação saem com expressão
     * regular. Antes isso acontecia em cada linha a cada busca — dezenas de
     * milhares de vezes por tecla. Agora acontece uma vez, na primeira busca,
     * e as seguintes só comparam texto.
     */
    /** [origem]: "saimo" (acervo publicado) ou "lista:<id>" (acervo de uma lista da pessoa). */
    class Entrada(val achado: Achado, val chave: String, val origem: String = "saimo") {
        val titulo get() = achado.titulo
        val serie get() = achado.serie
    }

    @Volatile
    private var indice: List<Entrada>? = null

    @Volatile
    private var porTitulo: Pair<HashMap<String, Achado>, HashMap<String, Achado>>? = null

    /**
     * Um título do acervo pelo nome exato, sem copiar o índice: os mapas
     * apontam para os mesmos objetos da busca.
     */
    private suspend fun acharBruto(context: Context, titulo: String, serie: Boolean): Achado? {
        val mapas = porTitulo ?: run {
            val f = HashMap<String, Achado>(40_000)
            val s = HashMap<String, Achado>(12_000)
            for (e in entradas(context)) (if (e.serie) s else f).putIfAbsent(e.titulo, e.achado)
            (f to s).also { porTitulo = it }
        }
        val mapa = if (serie) mapas.second else mapas.first
        return mapa[titulo] ?: mapa[Generos.semAno(titulo)]
    }

    private var entradasFiltradas: Pair<Int, List<Entrada>>? = null

    /** O acervo inteiro, já sem o que a pessoa desligou em "O que mostrar". */
    suspend fun entradas(context: Context): List<Entrada> {
        val todas = entradasBruto(context)
        if (OnDemandFiltro.tudoLigado(context)) return todas
        val v = OnDemandFiltro.versao.get()
        entradasFiltradas?.let { (versao, lista) -> if (versao == v && lista.size <= todas.size) return lista }
        CategoriasVod.carregar(context)
        val filtrada = todas.filter { OnDemandFiltro.permite(context, it.achado.titulo, it.achado.serie) }
        entradasFiltradas = v to filtrada
        return filtrada
    }

    private suspend fun entradasBruto(context: Context): List<Entrada> = withContext(Dispatchers.IO) {
        indice?.let { return@withContext it }
        // Cada texto com a origem dele: o filtro Origem separa o acervo do Saimo
        // do de cada lista que a pessoa colocou.
        val textos = origens().mapNotNull { o -> arquivoDe(context, o, "busca.txt")?.let { chaveDaOrigem(o) to it } }
        if (textos.isEmpty()) return@withContext emptyList()
        val out = ArrayList<Entrada>(50_000)
        for ((origem, texto) in textos) for (linha in texto.lineSequence()) {
            val campos = linha.split("\t")
            if (campos.size < 3 || campos[0].isBlank()) continue
            // Linha sem nome, só com ano (" (2024)"), é defeito do gerador.
            if (Generos.semAno(campos[0]).isBlank()) continue
            val ano = campos.getOrNull(3).orEmpty()
            val achado = Achado(campos[0], campos[1] == "s", campos[2], ano)
            val chave = normalizar(Generos.semAno(campos[0]))
            out += Entrada(achado, chave, origem)
        }
        indice = out
        out
    }

    /**
     * Procura no acervo inteiro, do mais parecido para o menos.
     *
     * Nome igual vem primeiro, depois o que começa pelo termo, depois o que
     * tem uma palavra começando por ele, e por fim o que só contém. Se isso
     * não achar quase nada, as palavras valem em qualquer ordem e com uma letra
     * trocada — "vingadores ultimato", "avatr", "coracao".
     */
    private suspend fun buscarBruto(context: Context, termo: String, limite: Int = 120): List<Achado> =
        withContext(Dispatchers.Default) {
            val alvo = normalizar(termo)
            if (alvo.isEmpty()) return@withContext emptyList()
            val pedacos = alvo.split(' ').filter { it.isNotEmpty() }
            val pontos = ArrayList<Pair<Int, Entrada>>()
            for (entrada in entradas(context)) {
                val p = pontuar(entrada, alvo, pedacos)
                if (p < Int.MAX_VALUE) pontos += p to entrada
            }
            if (pontos.size < 8 && alvo.length >= 4) {
                val ja = pontos.mapTo(HashSet()) { it.second }
                for (entrada in entradas(context)) {
                    if (entrada in ja) continue
                    val palavras = entrada.chave.split(' ')
                    if (pedacos.all { p -> palavras.any { quase(it, p) } }) pontos += 50 to entrada
                }
            }
            pontos.sortWith(compareBy({ it.first }, { it.second.chave.length }))
            pontos.take(limite).map { it.second.achado }
        }

    private fun pontuar(e: Entrada, alvo: String, pedacos: List<String>): Int = when {
        e.chave == alvo -> 0
        e.chave.startsWith(alvo) -> 1
        e.chave.contains(" $alvo") -> 2
        e.chave.contains(alvo) -> 3
        pedacos.size > 1 && pedacos.all { p -> e.chave.startsWith(p) || e.chave.contains(" $p") } -> 4
        else -> Int.MAX_VALUE
    }

    /** Uma letra a mais, a menos ou trocada — o erro de quem digita no controle. */
    private fun quase(palavra: String, termo: String): Boolean {
        if (termo.length < 4) return palavra.startsWith(termo)
        if (palavra.startsWith(termo)) return true
        val a = if (palavra.length > termo.length + 1) palavra.take(termo.length + 1) else palavra
        if (kotlin.math.abs(a.length - termo.length) > 1) return false
        var i = 0; var j = 0; var erros = 0
        while (i < a.length && j < termo.length) {
            if (a[i] == termo[j]) { i++; j++; continue }
            if (++erros > 1) return false
            when {
                a.length > termo.length -> i++
                a.length < termo.length -> j++
                else -> { i++; j++ }
            }
        }
        return erros + (a.length - i) + (termo.length - j) <= 1
    }

    private val MARCAS = Regex("\\p{Mn}+")
    private val NAO_ALFANUMERICO = Regex("[^a-z0-9]+")

    fun normalizar(texto: String): String =
        NAO_ALFANUMERICO.replace(
            MARCAS.replace(java.text.Normalizer.normalize(texto, java.text.Normalizer.Form.NFD), "")
                .lowercase(), " ").trim()

    /**
     * Acha no acervo de hoje um título guardado antes (favorito, "continuar").
     * Nome + letra mudam quando as fontes mudam; o id do TMDB não. Ordem: o
     * mesmo endereço, o id do TMDB, o nome sem acento/caixa/pontuação/ano.
     */
    suspend fun reencontrar(context: Context, alvo: Alvo): Alvo {
        if (alvo.colecao.isNotEmpty() || alvo.letra.isBlank()) return alvo
        val todas = entradas(context)
        if (todas.isEmpty()) return alvo
        if (todas.any { it.serie == alvo.serie && it.achado.letra == alvo.letra && it.achado.titulo == alvo.titulo }) return alvo
        val mesmoTipo = todas.filter { it.serie == alvo.serie }
        Generos.carregar(context)
        val id = alvo.tmdbId.takeIf { it > 0 } ?: Generos.id(alvo.nomeCompleto, alvo.serie) ?: Generos.id(alvo.titulo, alvo.serie)
        var achada: Entrada? = null
        if (id != null && id > 0) {
            val doId = mesmoTipo.filter { Generos.id(it.achado.titulo, it.serie) == id }
            achada = doId.firstOrNull { alvo.ano.isNotBlank() && it.achado.ano == alvo.ano } ?: doId.firstOrNull()
        }
        if (achada == null) {
            val k = normalizar(Generos.semAno(alvo.titulo))
            if (k.isNotBlank()) {
                val iguais = mesmoTipo.filter { normalizar(Generos.semAno(it.achado.titulo)) == k }
                achada = iguais.firstOrNull { alvo.ano.isNotBlank() && it.achado.ano == alvo.ano } ?: iguais.firstOrNull()
            }
        }
        return achada?.let {
            alvo.copy(titulo = it.achado.titulo, letra = it.achado.letra, ano = it.achado.ano,
                tmdbId = if (alvo.tmdbId > 0) alvo.tmdbId else (id ?: 0))
        } ?: alvo
    }

    /** Um filme específico, pelo nome, dentro da letra dele. */
    suspend fun filme(context: Context, achado: Achado): Filme? =
        filmes(context, achado.letra).firstOrNull { it.titulo == achado.titulo }
            // O título é novo e a letra em disco é de antes dele: baixa de novo.
            ?: filmes(context, achado.letra, fresco = true).firstOrNull { it.titulo == achado.titulo }

    /** Uma série específica, pelo nome, dentro da letra dela. */
    suspend fun serie(context: Context, achado: Achado): Serie? {
        val igual = { it: Serie -> it.titulo == achado.titulo && (achado.ano.isBlank() || it.ano == achado.ano) }
        return series(context, achado.letra).firstOrNull(igual)
            ?: series(context, achado.letra, fresco = true).firstOrNull(igual)
    }

    /**
     * Episódios de uma série. Baixa só o pedaço em que ela está.
     *
     * O pedaço em disco pode ser de antes da série (ou do número do pedaço que a
     * letra de hoje aponta): achar a série e não achar episódio nenhum nunca é
     * "série sem fonte", é cópia velha ou download que falhou. Aí baixa de novo
     * a letra e o pedaço, sem passar pelo disco. Sem isto a TV Box, que guarda o
     * acervo por mais tempo e tem rede e memória piores, abria a série sem
     * nenhuma fonte enquanto o celular, com cópia mais nova, tocava normal.
     */
    suspend fun episodios(context: Context, letra: String, serie: Serie): List<Episodio> {
        // Os links vêm como "servidor:id": sem a lista de servidores o montar devolve vazio e o
        // episódio some. Abrindo direto do Continuar/Favoritos/Connect o índice ainda não foi lido
        // (o TV Box, que perde o processo com pouca memória, cai nisso toda hora).
        if (bases.isEmpty() && BASE != null) indicePublicado(context)
        val nome = "series-${gaveta(letra)}-${serie.pedaco}.txt"
        val doDisco = lerEpisodios(arquivoDe(context, serie.origem?.let(::File), nome), serie)
        if (doDisco.isNotEmpty() || serie.origem != null) return doDisco

        val nova = series(context, letra, fresco = true)
            .firstOrNull { it.titulo == serie.titulo && (serie.ano.isBlank() || it.ano == serie.ano) } ?: serie
        val nomeNovo = "series-${gaveta(letra)}-${nova.pedaco}.txt"
        return lerEpisodios(arquivoDe(context, null, nomeNovo, fresco = true), nova)
    }

    private fun lerEpisodios(texto: String?, serie: Serie): List<Episodio> {
        texto ?: return emptyList()
        val out = mutableListOf<Episodio>()
        var dentro = false
        for (linha in texto.lineSequence()) {
            if (linha.startsWith("@")) {
                if (dentro) break
                val identidade = linha.substring(1).split("\t", limit = 2)
                val anoChunk = identidade.getOrNull(1).orEmpty()
                dentro = identidade[0] == serie.titulo &&
                    (anoChunk == serie.ano || anoChunk.isEmpty() || serie.ano.isEmpty())
                continue
            }
            if (!dentro) continue
            val campos = linha.split("\t")
            if (campos.size < 4) continue
            val urls = FontesDesativadas.peneirar(
                campos[3].split(",").filter { it.isNotBlank() }.map(::montar).filter { it.isNotEmpty() })
            if (urls.isEmpty()) continue
            out += Episodio(
                campos[0].toIntOrNull() ?: 0,
                campos[1].toIntOrNull() ?: 0,
                campos[2],
                urls)
        }
        return out
    }

    /** Coleções pequenas publicadas pelo gerador RedeFlix, já com episódios. */
    private suspend fun colecaoBruto(context: Context, tipo: String): List<SerieColecao> {
        require(tipo == "animes" || tipo == "doramas")
        if (bases.isEmpty()) indice(context)
        colecoes[tipo]?.let { return it }
        val nome = "redeflix/links-$tipo.txt"
        // Uma vez por abertura do app: antes cada tela que tocava na coleção
        // baixava o arquivo inteiro de novo. O disco é conferido por trás.
        val texto = arquivo(context, nome) ?: return emptyList()
        data class Parcial(
            val titulo: String,
            val ano: String,
            val tmdbId: String,
            val episodios: MutableList<Episodio> = mutableListOf(),
        )
        val out = mutableListOf<Parcial>()
        var atual: Parcial? = null
        for (linha in texto.lineSequence()) {
            if (linha.isBlank()) continue
            if (linha.startsWith("@")) {
                val campos = linha.drop(1).split("\t")
                val titulo = campos.getOrNull(0).orEmpty().trim()
                atual = if (titulo.isBlank()) null else Parcial(
                    titulo, campos.getOrNull(1).orEmpty().trim(),
                    campos.getOrNull(2).orEmpty().trim()).also(out::add)
                continue
            }
            val destino = atual ?: continue
            val campos = linha.split("\t")
            if (campos.size < 4) continue
            val urls = FontesDesativadas.peneirar(
                campos[3].split(",").map(String::trim).map(::montar)
                    .filter(String::isNotEmpty))
            if (urls.isEmpty()) continue
            destino.episodios += Episodio(
                campos[0].toIntOrNull() ?: 0,
                campos[1].toIntOrNull() ?: 0,
                campos[2].ifBlank { "dub" },
                urls)
        }
        return out.filter { it.episodios.isNotEmpty() }
            .map { SerieColecao(it.titulo, it.ano, it.tmdbId, it.episodios) }
            .also { colecoes[tipo] = it }
    }

    private val colecoes = java.util.concurrent.ConcurrentHashMap<String, List<SerieColecao>>()

    /** Solta os índices de busca; a próxima busca os monta de novo do disco. */
    /** Esquece tudo o que foi lido: o endereço da lista mudou ou foi apagado. */
    fun limpar() {
        bases = emptyList()
        liberar()
        Destaques.limpar()
        Generos.limpar()
    }

    fun liberar() {
        indice = null
        porTitulo = null
        colecoes.clear()
    }

    /** Animes e doramas que batem com o termo — eles não estão no índice de busca. */
    private suspend fun buscarColecoesBruto(context: Context, termo: String): List<Pair<String, SerieColecao>> {
        val alvo = normalizar(termo)
        if (alvo.isEmpty()) return emptyList()
        return listOf("animes", "doramas").flatMap { tipo ->
            colecao(context, tipo).filter { normalizar(it.titulo).contains(alvo) }.map { tipo to it }
        }.sortedBy { if (normalizar(it.second.titulo).startsWith(alvo)) 0 else 1 }
    }

    /// O item guarda "base:resto"; o endereço inteiro sairia dezenas de vezes
    /// maior, e o começo é sempre o mesmo punhado de servidores.
    private fun montar(valor: String): String {
        return VodFormato.montar(valor, bases)
    }

    private fun conferirVersao(context: Context) {
        val pasta = File(context.filesDir, "vod").apply { mkdirs() }
        val marca = File(pasta, "versao.txt")
        val atual = runCatching { marca.readText() }.getOrNull()
        if (atual == VERSAO_CACHE) return
        pasta.listFiles()?.forEach { it.delete() }
        runCatching { marca.writeText(VERSAO_CACHE) }
    }

    /**
     * A letra em que o título está no catálogo: a primeira do nome, sem acento, como o
     * gerador publica ("The Boys" fica em T, "O Poderoso Chefão" em O). Tirar artigo aqui
     * mandava "The Boys" para B, onde a série não existe.
     */
    fun gavetaDaLetra(titulo: String): String {
        val limpo = java.text.Normalizer.normalize(Generos.semAno(titulo).trim(), java.text.Normalizer.Form.NFKD)
            .filter { it.code < 128 }
        val c = limpo.firstOrNull()?.uppercaseChar() ?: return "#"
        return if (c in 'A'..'Z') c.toString() else "#"
    }

    private fun gaveta(letra: String) = if (letra == "#") "%23" else letra

    /**
     * Conteúdo do arquivo, do disco quando já foi baixado.
     *
     * O catálogo muda de vez em quando e nunca no meio de uma navegação, então
     * o que está em disco serve: poupa a rede e faz a segunda visita abrir na
     * hora.
     */
    /// Depois disto o arquivo em disco é conferido com o servidor, por trás.
    private const val VALIDADE_MS = 6 * 60 * 60 * 1000L

    private val fundo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val conferindo = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun local(context: Context, nome: String): File {
        val pasta = File(context.filesDir, "vod").apply { mkdirs() }
        return File(pasta, nome.replace("%23", "hash")).also { it.parentFile?.mkdirs() }
    }

    /**
     * Conteúdo do arquivo: o do disco na hora, conferido com o servidor depois.
     *
     * Antes o que estava em disco valia para sempre — só a troca de servidores
     * limpava a pasta. O catálogo muda todo dia (título novo, link corrigido),
     * e a TV Box ficava com o de semanas atrás: o destaque novo abria uma ficha
     * cujo "Assistir" não achava o filme. Agora o disco continua servindo a
     * abertura instantânea, e passadas seis horas uma pergunta barata ao
     * servidor (ETag: 304 quando nada mudou) traz a versão nova para a próxima
     * vez. [fresco] pula o disco — é o que se usa quando um título não foi
     * achado no arquivo local.
     */
    /** Um arquivo publicado do acervo (com o mesmo cache em disco dos outros). */
    suspend fun texto(context: Context, nome: String): String? = arquivo(context, nome)

    private suspend fun arquivo(context: Context, nome: String, fresco: Boolean = false): String? =
        withContext(Dispatchers.IO) {
            val local = local(context, nome)
            if (!fresco && local.exists() && local.length() > 0) {
                if (System.currentTimeMillis() - local.lastModified() > VALIDADE_MS) conferirDepois(context, nome)
                return@withContext runCatching { Cofre.ler(local) }.getOrNull()
            }
            baixar(context, nome) ?: runCatching { if (local.exists()) Cofre.ler(local) else null }.getOrNull()
        }

    private fun conferirDepois(context: Context, nome: String) {
        if (!conferindo.add(nome)) return
        fundo.launch {
            try {
                baixar(context, nome)
            } finally {
                conferindo.remove(nome)
            }
        }
    }

    /** Busca o arquivo na rede e guarda em disco; 304 só renova a data. */
    private fun baixar(context: Context, nome: String): String? {
        val base = BASE ?: return null
        val local = local(context, nome)
        val etag = File(local.path + ".etag")
        val texto = runCatching {
            val request = Request.Builder().url(base + nome)
                .header("User-Agent", Playback.DEFAULT_USER_AGENT)
                .apply {
                    if (local.exists() && etag.exists()) header("If-None-Match", etag.readText())
                }
                .build()
            Playback.client.newCall(request).execute().use { resposta ->
                if (resposta.code == 304) {
                    local.setLastModified(System.currentTimeMillis())
                    return runCatching { Cofre.ler(local) }.getOrNull()
                }
                if (!resposta.isSuccessful) return null
                resposta.header("ETag")?.let { runCatching { etag.writeText(it) } }
                resposta.body?.string()
            }
        }.getOrNull() ?: return null

        runCatching { Cofre.gravar(local, texto) }
        // O índice de busca montado em memória é do arquivo antigo.
        if (nome == "busca.txt") { indice = null; porTitulo = null }
        return texto
    }

    // ---------- Perfil Kids: o filtro mora aqui, na leitura (ver Kids.kt) ----------

    suspend fun filmes(context: Context, letra: String, reservados: Boolean = false, fresco: Boolean = false): List<Filme> =
        Kids.filtrar(context, OnDemandFiltro.filtrar(context, filmesBruto(context, letra, reservados, fresco), { it.titulo }, { false }), { it.titulo }, { false })

    suspend fun series(context: Context, letra: String, fresco: Boolean = false): List<Serie> =
        Kids.filtrar(context, OnDemandFiltro.filtrar(context, seriesBruto(context, letra, fresco), { it.titulo }, { true }), { it.titulo }, { true })

    suspend fun todos(context: Context, serie: Boolean): List<Achado> =
        Kids.filtrar(context, OnDemandFiltro.filtrar(context, todosBruto(context, serie), { it.titulo }, { it.serie }), { it.titulo }, { it.serie })

    suspend fun achar(context: Context, titulo: String, serie: Boolean): Achado? =
        acharBruto(context, titulo, serie)?.let { a -> Kids.filtrar(context, listOf(a), { it.titulo }, { it.serie }).firstOrNull() }

    suspend fun buscar(context: Context, termo: String, limite: Int = 120): List<Achado> =
        Kids.filtrar(context, OnDemandFiltro.filtrar(context, buscarBruto(context, termo, limite), { it.titulo }, { it.serie }), { it.titulo }, { it.serie })

    suspend fun colecao(context: Context, tipo: String): List<SerieColecao> =
        if (!OnDemandFiltro.visivel(context, if (tipo == "animes") OnDemandFiltro.Cat.ANIMES else OnDemandFiltro.Cat.DORAMAS)) emptyList()
        else Kids.filtrar(context, colecaoBruto(context, tipo), { it.titulo }, { true })

    suspend fun buscarColecoes(context: Context, termo: String): List<Pair<String, SerieColecao>> =
        Kids.filtrar(context, OnDemandFiltro.filtrar(context, buscarColecoesBruto(context, termo), { it.second.titulo }, { true }, { it.first }), { it.second.titulo }, { true })
}
