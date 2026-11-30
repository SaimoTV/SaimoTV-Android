package br.com.saimo.tv

import java.text.Normalizer
import java.util.Locale

/**
 * Filtro da tela Eventos: por esporte e por campeonato (TV Box e celular).
 *
 * A agenda não diz o esporte; ele sai do nome do campeonato e dos times
 * ("Superliga" é vôlei, "NBA" é basquete...). O que não se reconhece é futebol,
 * que é quase tudo. A escolha vale até o app fechar.
 */
object FiltroEventos {

    @Volatile var esporte: String? = null
    @Volatile var campeonato: String? = null

    private val REGRAS: List<Pair<Regex, String>> = listOf(
        Regex("\\b(volei|voleibol|volleyball|superliga|vnl)\\b") to "Vôlei",
        Regex("\\b(futsal|lnf)\\b") to "Futsal",
        Regex("\\b(nba|nbb|wnba|basquete|basketball|euroleague|euroliga|fiba|ncaab|ncaaw|acb|lnb)\\b") to "Basquete",
        Regex("\\b(nfl|futebol americano|ncaaf|college football)\\b") to "Futebol americano",
        Regex("\\b(ufc|mma|boxe|boxing|pfl|bellator|luta|lutas|wwe)\\b") to "Lutas",
        Regex("\\b(formula|f1|f2|f3|motogp|nascar|stock car|indy|indycar|rally|wec|automobilismo)\\b") to "Automobilismo",
        Regex("\\b(atp|wta|tenis|tennis|wimbledon|roland garros|copa davis|davis cup)\\b") to "Tênis",
        Regex("\\b(nhl|hoquei|hockey)\\b") to "Hóquei",
        Regex("\\b(mlb|beisebol|baseball)\\b") to "Beisebol",
        Regex("\\b(handebol|handball)\\b") to "Handebol",
        Regex("\\b(golfe|golf|pga|lpga)\\b") to "Golfe",
        Regex("\\b(rugby)\\b") to "Rúgbi",
    )

    private fun normalizar(s: String) =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

    fun esporteDe(j: AgendaDeJogos.Jogo): String {
        val t = normalizar("${j.liga} ${j.casa} ${j.fora}")
        return REGRAS.firstOrNull { it.first.containsMatchIn(t) }?.second ?: "Futebol"
    }

    fun campeonatoDe(j: AgendaDeJogos.Jogo): String = j.liga.ifBlank { "Outros" }

    /** Os jogos que passam no filtro escolhido. */
    fun aplicar(jogos: List<AgendaDeJogos.Jogo>): List<AgendaDeJogos.Jogo> {
        val e = esporte; val c = campeonato
        return jogos.filter { (e == null || esporteDe(it) == e) && (c == null || campeonatoDe(it) == c) }
    }

    /** Esportes com quantos jogos cada um, do que tem mais para o que tem menos. */
    fun esportes(jogos: List<AgendaDeJogos.Jogo>): List<Pair<String, Int>> =
        jogos.groupingBy { esporteDe(it) }.eachCount().toList().sortedByDescending { it.second }

    /** Campeonatos (do esporte escolhido, se houver) com quantos jogos cada um. */
    fun campeonatos(jogos: List<AgendaDeJogos.Jogo>): List<Pair<String, Int>> =
        jogos.filter { esporte == null || esporteDe(it) == esporte }
            .groupingBy { campeonatoDe(it) }.eachCount().toList().sortedByDescending { it.second }

    fun escolherEsporte(nome: String?) {
        esporte = nome
        campeonato = null
    }

    fun limpar() { esporte = null; campeonato = null }

    val ativo: Boolean get() = esporte != null || campeonato != null
}
