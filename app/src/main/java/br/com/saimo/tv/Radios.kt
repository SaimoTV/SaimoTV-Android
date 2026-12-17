package br.com.saimo.tv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.text.Normalizer
import java.util.Locale

/**
 * A lista de rádios: `radios.txt` do endereço da lista de canais
 * ([Enderecos.canais]), uma por linha, `nome|endereço|logo` (o logo é opcional).
 *
 * O app não traz rádio nenhuma. A tela mostra na hora a última lista guardada
 * em disco e busca a do endereço por trás; sem endereço, fica vazia.
 */
object Radios {

    /** [estiloDado] e [uf] vêm da lista (`nome|url|logo|estilo|uf`); sem eles o estilo sai do nome. */
    data class Radio(val nome: String, val url: String, val logo: String?, val estiloDado: String? = null, val uf: String? = null)

    /** Um estilo de rádio, achado pelo nome dela. */
    data class Estilo(val titulo: String, val palavras: List<String>)

    private const val ARQUIVO = "radios.txt"

    /// A ordem conta: rádio que cabe em dois estilos fica no primeiro.
    val ESTILOS = listOf(
        Estilo("Notícias e esporte", listOf("news", "noticia", "cbn", "gaucha", "itatiaia", "tupi", "esporte", "jornal", "bandnews", "radio globo", "eldorado", "bandeirantes")),
        Estilo("Gospel e católicas", listOf("gospel", "evangel", "catolic", "crista", "louvor", "aleluia", "cancao nova", "novo tempo", "aparecida", "fe ", "deus", "jesus", "igreja", "biblia")),
        Estilo("Sertanejo", listOf("sertanej", "caipira", "moda de viola")),
        Estilo("Forró e regional", listOf("forro", "piseiro", "brega", "axe", "nordest")),
        Estilo("MPB, samba e pagode", listOf("mpb", "samba", "pagode")),
        Estilo("Rock e metal", listOf("rock", "metal", "kiss", "punk")),
        Estilo("Hip hop e funk", listOf("hip hop", "rap", "funk", "reggae")),
        Estilo("Eletrônica e dance", listOf("eletro", "dance", "club", "pulse")),
        Estilo("Retrô e flashback", listOf("flashback", "retro", "vintage", "oldies", "saudade")),
        Estilo("Clássica e jazz", listOf("classic", "jazz", "instrumental", "lounge")),
        Estilo("Pop e hits", listOf("pop", "hits", "mix", "jovem pan", "transamerica", "energia", "top")),
        Estilo("Infantil", listOf("infantil", "kids")),
        Estilo("Educativa e cultural", listOf("educativa", "cultura", "universit")),
        Estilo("Internacional", emptyList()),
        Estilo("Variadas", emptyList()),
    )

    /// Compilada uma vez: `chave` roda para cada rádio a cada desenho da lista.
    private val ACENTOS = Regex("\\p{M}+")

    /** Nome sem acento e em minúsculas, para achar o estilo. */
    fun chave(nome: String): String =
        Normalizer.normalize(nome, Normalizer.Form.NFD).replace(ACENTOS, "").lowercase(Locale.ROOT)

    fun estiloDe(radio: Radio): Estilo? {
        radio.estiloDado?.let { d -> return ESTILOS.firstOrNull { it.titulo == d } ?: Estilo(d, emptyList()) }
        val nome = chave(radio.nome) + " "
        return ESTILOS.firstOrNull { e -> e.palavras.any { nome.contains(it) } }
    }

    private fun ler(texto: String): List<Radio> = texto.lineSequence().mapNotNull { linha ->
        val partes = linha.split("|")
        val nome = partes.getOrNull(0)?.trim().orEmpty()
        val url = partes.getOrNull(1)?.trim().orEmpty()
        if (nome.isEmpty() || !url.startsWith("http")) return@mapNotNull null
        Radio(nome, url, partes.getOrNull(2)?.trim()?.takeIf { it.startsWith("http") },
            partes.getOrNull(3)?.trim()?.takeIf { it.isNotEmpty() }, partes.getOrNull(4)?.trim()?.takeIf { it.isNotEmpty() })
    }.distinctBy { it.nome }.toList()

    /** O que já está no aparelho: a última lista baixada. Rápido, sem rede. */
    fun locais(context: Context): List<Radio> {
        val arquivo = File(context.filesDir, ARQUIVO)
        return runCatching { arquivo.takeIf { it.exists() }?.let { Cofre.ler(it) } }.getOrNull()
            ?.let { ler(it) }.orEmpty()
    }

    /**
     * A lista do repositório, guardada em disco para a próxima vez. Nula quando
     * a rede falhou ou veio outra coisa (página de erro, arquivo vazio) — aí
     * fica valendo a local.
     */
    suspend fun baixar(context: Context): List<Radio>? = withContext(Dispatchers.IO) {
        val base = Enderecos.canais ?: return@withContext null
        val texto = runCatching {
            val pedido = Request.Builder().url(base + ARQUIVO)
                .header("User-Agent", Playback.DEFAULT_USER_AGENT)
                .build()
            Playback.client.newCall(pedido).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
        }.getOrNull() ?: return@withContext null
        val lista = ler(texto).takeIf { it.size >= 10 } ?: return@withContext null
        runCatching { Cofre.gravar(File(context.filesDir, ARQUIVO), texto) }
        lista
    }

    // MARK: - Ouvidas por último

    private fun prefs(context: Context) = Perfis.prefs(context, "radios")

    /** Nomes das rádios ouvidas, da mais recente para a mais antiga. */
    fun recentes(context: Context): List<String> =
        prefs(context).getString("recentes", "").orEmpty().split("\n").filter { it.isNotBlank() }

    fun ouviu(context: Context, nome: String) {
        val nova = (listOf(nome) + recentes(context).filterNot { it == nome }).take(12)
        prefs(context).edit().putString("recentes", nova.joinToString("\n")).apply()
    }
}
