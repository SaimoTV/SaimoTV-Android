package br.com.saimo.tv

import android.content.Context

/**
 * Filtro do Ao vivo: todas as listas ou só uma que a pessoa colocou (a lista
 * principal, uma de "Minhas listas" ou um addon de canais). Guardado por perfil;
 * a lista que sumiu volta para "todas".
 */
object FiltroDeLista {

    class Opcao(val id: String, val nome: String)

    private const val ARQUIVO = "filtro_de_lista"
    private const val PRINCIPAL = "principal"

    private fun prefs(context: Context) = Perfis.prefs(context, ARQUIVO)

    private fun escolhida(context: Context) = prefs(context).getString("lista", "").orEmpty()

    private fun fonte(canal: Channel) = canal.sources.firstOrNull()?.url.orEmpty()

    /** Id da lista para os endereços que vieram dela; o que sobra é a lista principal. */
    private fun origens(): List<Pair<Opcao, Set<String>>> =
        MinhasListas.todas().filter { it.ativa }.map { Opcao("l:${it.id}", it.nome) to MinhasListas.fontesDe(it.id) } +
            AddonsStore.ativos().map { Opcao("a:${it.id}", it.nome) to AddonsCanais.fontesDe(it) }

    private class Separacao(val opcoes: List<Opcao>, val escolha: String, val visiveis: List<Channel>)

    private fun separar(context: Context, canais: List<Channel>): Separacao {
        val origens = origens()
        val deFora = origens.flatMapTo(HashSet()) { it.second }
        val opcoes = ArrayList<Opcao>()
        if (canais.any { fonte(it) !in deFora }) opcoes += Opcao(PRINCIPAL, context.getString(R.string.filtro_lista_principal))
        opcoes += origens.filter { (_, urls) -> canais.any { fonte(it) in urls } }.map { it.first }
        val escolha = escolhida(context).takeIf { e -> opcoes.size > 1 && opcoes.any { it.id == e } }.orEmpty()
        val visiveis = when (escolha) {
            "" -> canais
            PRINCIPAL -> canais.filter { fonte(it) !in deFora }
            else -> origens.first { it.first.id == escolha }.second.let { urls -> canais.filter { fonte(it) in urls } }
        }
        return Separacao(if (opcoes.size > 1) opcoes else emptyList(), escolha, visiveis)
    }

    /** Os canais que o Ao vivo mostra com o filtro escolhido. */
    fun aplicar(context: Context, canais: List<Channel>): List<Channel> = separar(context, canais).visiveis

    /** Texto do botão ("Lista: Todas"); nulo quando só há uma fonte e não há o que filtrar. */
    fun rotulo(context: Context, canais: List<Channel>): String? {
        val s = separar(context, canais)
        if (s.opcoes.isEmpty()) return null
        val nome = s.opcoes.firstOrNull { it.id == s.escolha }?.nome ?: context.getString(R.string.filtro_lista_todas)
        return context.getString(R.string.filtro_lista_rotulo, nome)
    }

    fun escolher(activity: android.app.Activity, canais: List<Channel>, aoMudar: () -> Unit) {
        val s = separar(activity, canais)
        val todas = Opcao("", activity.getString(R.string.filtro_lista_todas))
        Painel.mostrar(activity, activity.getString(R.string.filtro_lista_titulo), (listOf(todas) + s.opcoes).map { o ->
            Painel.Item(o.nome, marcado = o.id == s.escolha) {
                prefs(activity).edit().putString("lista", o.id).apply()
                aoMudar()
            }
        })
    }
}
