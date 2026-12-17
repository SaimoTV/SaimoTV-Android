package br.com.saimo.tv

import android.app.Activity
import android.content.Context
import java.text.Normalizer

/**
 * Canais regionais das redes Globo, SBT, Record e Band (contrato em docs/canais-regionais.md).
 *
 * Três jeitos de ver: `todos` (cada praça no seu canal), `escolher` (só as praças marcadas) e
 * `agrupar` (padrão): um canal por rede, com as praças como fontes, cada uma com o nome da praça.
 */
object CanaisRegionais {
    enum class Modo(val id: String, val titulo: String, val detalhe: String) {
        TODOS("todos", "Ver todos os canais regionais", "Cada praça aparece como um canal."),
        ESCOLHER("escolher", "Escolher quais ver", "Você marca as praças que quer na lista."),
        AGRUPAR("agrupar", "Agrupar por rede (recomendado)", "Um canal por rede; as praças viram fontes, com o nome de cada uma."),
    }

    val redes = listOf("Globo", "SBT", "Record", "Band")
    private val naoRegional = setOf("news", "sports", "sport", "play", "filmes", "kids", "mais", "series", "novelas", "cine", "noticias", "plus", "msc")
    private val etiquetas = setOf("hd", "fhd", "sd", "4k", "uhd", "h265", "hevc")

    private fun prefs(c: Context) = c.getSharedPreferences("canais_regionais", Context.MODE_PRIVATE)

    fun modo(c: Context): Modo = Modo.values().firstOrNull { it.id == prefs(c).getString("modo", null) } ?: Modo.AGRUPAR
    fun em(c: Context): Long = prefs(c).getLong("em", 0L)
    fun definirModo(c: Context, m: Modo) = prefs(c).edit().putString("modo", m.id).putBoolean("perguntado", true).putLong("em", System.currentTimeMillis()).apply()
    /** Ajuste que veio da conta: vale se for mais novo que o daqui. */
    fun aplicarDaConta(c: Context, o: org.json.JSONObject): Boolean {
        val em = o.optLong("em")
        val m = Modo.values().firstOrNull { it.id == o.optString("modo") }
        if (m == null || em <= em(c)) return false
        val a = o.optJSONArray("escolhidos")
        val set = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }.toSet()
        prefs(c).edit().putString("modo", m.id).putBoolean("perguntado", true)
            .putStringSet("escolhidos", set).putLong("em", em).apply()
        return true
    }
    fun escolhidos(c: Context): Set<String> = prefs(c).getStringSet("escolhidos", emptySet()) ?: emptySet()
    fun definirEscolhidos(c: Context, s: Set<String>) = prefs(c).edit().putStringSet("escolhidos", s).putLong("em", System.currentTimeMillis()).apply()
    fun perguntado(c: Context) = prefs(c).getBoolean("perguntado", false)

    private fun normalizar(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
            .replace(Regex("[^a-z0-9]+"), " ").trim()

    /** (rede, praça) se o canal é regional de uma das quatro redes; praça vazia é o nacional. */
    fun regional(nome: String): Pair<String, String>? {
        val palavras = normalizar(nome).split(" ").filter { it.isNotEmpty() }
        val primeira = palavras.firstOrNull() ?: return null
        val rede = redes.firstOrNull { normalizar(it) == primeira } ?: return null
        val resto = palavras.drop(1).toMutableList()
        while (resto.isNotEmpty() && resto.last() in etiquetas) resto.removeAt(resto.size - 1)
        if (resto.firstOrNull() in naoRegional) return null
        val original = nome.trim().split(Regex("\\s+")).drop(1).toMutableList()
        while (original.isNotEmpty() && normalizar(original.last()) in etiquetas) original.removeAt(original.size - 1)
        return rede to original.joinToString(" ")
    }

    /** As praças (regionais com nome de praça), para a tela de escolha. */
    fun pracas(canais: List<Channel>): List<Channel> =
        canais.filter { regional(it.name)?.second?.isNotEmpty() == true }.sortedBy { it.name.lowercase() }

    fun aplicar(c: Context, canais: List<Channel>): List<Channel> = when (modo(c)) {
        Modo.TODOS -> canais
        Modo.ESCOLHER -> {
            val marcados = escolhidos(c)
            canais.filter { ch -> val r = regional(ch.name); r == null || r.second.isEmpty() || ch.name in marcados }
        }
        Modo.AGRUPAR -> agrupar(canais)
    }

    private fun agrupar(canais: List<Channel>): List<Channel> {
        val grupos = LinkedHashMap<String, MutableList<Channel>>()
        val saida = ArrayList<Channel>()
        val posicao = HashMap<String, Int>()
        for (ch in canais) {
            val r = regional(ch.name)
            if (r == null) { saida += ch; continue }
            if (r.first !in grupos) { posicao[r.first] = saida.size; saida += ch }
            grupos.getOrPut(r.first) { mutableListOf() } += ch
        }
        for ((rede, membros) in grupos) {
            fun peso(ch: Channel): Int {
                val p = regional(ch.name)?.second.orEmpty()
                return if (p.isEmpty()) 0 else if (normalizar(p) == "sp") 1 else 2
            }
            val ordenados = membros.sortedWith(compareBy({ peso(it) }, { it.name.lowercase() }))
            val fontes = ArrayList<Source>()
            for (ch in ordenados) {
                val praca = regional(ch.name)?.second.orEmpty().ifEmpty { "Nacional" }
                ch.sources.forEachIndexed { i, s ->
                    fontes += s.copy(nome = if (ch.sources.size > 1) "$praca · ${i + 1}" else praca)
                }
            }
            val i = posicao[rede] ?: continue
            if (fontes.isEmpty()) continue
            saida[i] = Channel(rede, ordenados.firstNotNullOfOrNull { it.logo }, fontes, ordenados.firstNotNullOfOrNull { it.categoria })
        }
        return saida
    }

    /** O painel de configuração (Ajustes). [aoMudar] refaz a lista de canais na tela. */
    fun abrir(activity: Activity, aoMudar: () -> Unit) {
        val itens = Modo.values().map { m ->
            Painel.Item(m.titulo, m.detalhe, marcado = modo(activity) == m, fecha = false) {
                definirModo(activity, m)
                if (m == Modo.ESCOLHER && escolhidos(activity).isEmpty()) {
                    definirEscolhidos(activity, pracas(todos()).map { it.name }.toSet())
                }
                aoMudar()
                if (m == Modo.ESCOLHER) escolherPracas(activity, aoMudar)
            }
        }
        Painel.mostrar(activity, "Canais regionais", itens, subtitulo = "Globo, SBT, Record e Band")
    }

    fun escolherPracas(activity: Activity, aoMudar: () -> Unit) {
        val itens = pracas(todos()).map { ch ->
            Painel.Item(ch.name, marcado = ch.name in escolhidos(activity), fecha = false) {
                val e = escolhidos(activity).toMutableSet()
                if (!e.add(ch.name)) e.remove(ch.name)
                definirEscolhidos(activity, e)
                aoMudar()
                escolherPracas(activity, aoMudar)
            }
        }
        Painel.mostrar(activity, "Escolher as praças", itens)
    }

    /** A lista inteira (antes de agrupar), para a tela de escolha. */
    private fun todos(): List<Channel> = ultimaLista

    @Volatile private var ultimaLista: List<Channel> = emptyList()

    /** Guarda a lista inteira que chegou (cada tela chama ao montar a sua). */
    fun lembrar(canais: List<Channel>) { ultimaLista = canais }

    /** Pergunta uma vez, na primeira abertura com praças na lista. */
    fun perguntarSePreciso(activity: Activity, aoMudar: () -> Unit) {
        if (perguntado(activity) || pracas(todos()).isEmpty() || activity.isFinishing || activity.isDestroyed) return
        // Com mensagem, o AlertDialog não mostra lista de itens: as três escolhas são botões.
        fun escolher(m: Modo) {
            definirModo(activity, m)
            if (m == Modo.ESCOLHER) definirEscolhidos(activity, pracas(todos()).map { it.name }.toSet())
            aoMudar()
            if (m == Modo.ESCOLHER) escolherPracas(activity, aoMudar)
        }
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle("Canais regionais")
            .setMessage("Globo, SBT, Record e Band têm um canal para cada praça. Agrupar mostra um canal por rede e as praças viram fontes. Dá para mudar em Ajustes.")
            .setPositiveButton(Modo.AGRUPAR.titulo) { _, _ -> escolher(Modo.AGRUPAR) }
            .setNegativeButton(Modo.TODOS.titulo) { _, _ -> escolher(Modo.TODOS) }
            .setNeutralButton(Modo.ESCOLHER.titulo) { _, _ -> escolher(Modo.ESCOLHER) }
            .setCancelable(false)
            .show()
    }
}
