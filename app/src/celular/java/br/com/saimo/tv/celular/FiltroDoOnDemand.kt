package br.com.saimo.tv.celular

import android.app.Activity
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.Generos
import br.com.saimo.tv.InfoDosTitulos
import br.com.saimo.tv.OnDemandFiltro
import br.com.saimo.tv.Painel
import br.com.saimo.tv.R

/**
 * A engrenagem do On Demand no celular: "O que mostrar" (as categorias e os eventos)
 * e "Filtrar" com os mesmos filtros da grade do TV Box (gênero, ano, idade, país, nota).
 * Os filtros valem para as fileiras do On Demand enquanto o app está aberto.
 */
@UnstableApi
internal object FiltroDoOnDemand {
    var genero = ""
    var anos: IntRange? = null
    var rotuloAnos = ""
    var idadeMax: Int? = null
    var notaMin = 0
    var pais: String? = null
    /** 0 todos, 1 só os já assistidos, 2 só os não assistidos. */
    var vistos = 0
    private var assistidos: Set<String> = emptySet()

    val ativo: Boolean get() = genero.isNotEmpty() || anos != null || idadeMax != null || notaMin > 0 || pais != null || vistos != 0

    fun limpar() { genero = ""; anos = null; rotuloAnos = ""; idadeMax = null; notaMin = 0; pais = null; vistos = 0 }

    /** Lê o que já foi assistido uma vez antes de filtrar as fileiras (fora da thread principal). */
    fun prepararVistos(c: android.content.Context) { assistidos = if (vistos != 0) br.com.saimo.tv.Progresso.titulosAssistidos(c) else emptySet() }

    fun passa(titulo: String, serie: Boolean, anoDoTitulo: Int = 0): Boolean {
        if (!ativo) return true
        if (genero.isNotEmpty() && !Generos.tem(titulo, serie, genero)) return false
        if (vistos != 0 && br.com.saimo.tv.Progresso.foiAssistido(assistidos, titulo, serie) != (vistos == 1)) return false
        if (anos != null || idadeMax != null || notaMin > 0 || pais != null) {
            val d = InfoDosTitulos.de(titulo, serie)
            val ano = d?.ano?.takeIf { it > 0 } ?: anoDoTitulo
            if (anos != null && ano !in anos!!) return false
            if (idadeMax != null && !(d != null && d.idade in 0..idadeMax!!)) return false
            if (notaMin > 0 && !(d != null && d.nota >= notaMin)) return false
            if (pais != null && d?.pais != pais) return false
        }
        return true
    }

    fun resumo(a: Activity): String {
        if (!ativo) return a.getString(R.string.vod_todos)
        return listOfNotNull(
            genero.ifEmpty { null }, rotuloAnos.ifEmpty { null },
            idadeMax?.let { if (it == 0) a.getString(R.string.grade_livre) else a.getString(R.string.grade_ate_idade, it) },
            notaMin.takeIf { it > 0 }?.let { a.getString(R.string.grade_nota_min, it) },
            pais?.let { p -> InfoDosTitulos.paises.firstOrNull { it.first == p }?.second },
            when (vistos) { 1 -> a.getString(R.string.grade_vistos_so_curto); 2 -> a.getString(R.string.grade_vistos_nao_curto); else -> null },
        ).joinToString(" · ")
    }

    /** Abre o menu da engrenagem; [aoMudar] roda quando algo que afeta as fileiras mudou. */
    fun abrir(a: Activity, aoMudar: () -> Unit) {
        val itens = mutableListOf(
            Painel.Item(a.getString(R.string.celular_o_que_mostrar), resumoMostrar(a), icone = R.drawable.ic_visibility) { oQueMostrar(a, aoMudar) },
            Painel.Item(a.getString(R.string.celular_filtrar), resumo(a), icone = R.drawable.ic_filter_list) { filtrar(a, aoMudar) },
        )
        if (ativo) itens += Painel.Item(a.getString(R.string.celular_limpar_filtros), icone = R.drawable.ic_close) { limpar(); aoMudar() }
        Painel.mostrar(a, a.getString(R.string.menu_on_demand), itens)
    }

    private fun resumoMostrar(a: Activity): String {
        val on = OnDemandFiltro.ligadas(a)
        val eventos = OnDemandFiltro.eventosVisiveis(a)
        return if (OnDemandFiltro.tudoLigadoComEventos(a)) a.getString(R.string.celular_tudo_ligado)
        else if (on.isEmpty() && !eventos) a.getString(R.string.celular_nada_ligado)
        else (on.map { a.getString(it.rotulo) } + listOfNotNull(a.getString(R.string.celular_eventos).takeIf { eventos })).joinToString(", ")
    }

    private fun oQueMostrar(a: Activity, aoMudar: () -> Unit) {
        val itens = OnDemandFiltro.Cat.values().map { cat ->
            Painel.Item(a.getString(cat.rotulo), marcado = OnDemandFiltro.visivel(a, cat), fecha = false) {
                OnDemandFiltro.definir(a, cat, !OnDemandFiltro.visivel(a, cat)); aoMudar(); oQueMostrar(a, aoMudar)
            }
        } + (if (br.com.saimo.tv.BuildConfig.LOJA) emptyList() else listOf(Painel.Item(a.getString(R.string.celular_eventos_jogos), marcado = OnDemandFiltro.eventosVisiveis(a), fecha = false) {
            OnDemandFiltro.definirEventos(a, !OnDemandFiltro.eventosVisiveis(a)); aoMudar(); oQueMostrar(a, aoMudar)
        }))
        Painel.mostrar(a, a.getString(R.string.celular_o_que_mostrar), itens, subtitulo = a.getString(R.string.celular_o_que_mostrar_dica))
    }

    private fun filtrar(a: Activity, aoMudar: () -> Unit) {
        val itens = mutableListOf(Painel.Item(a.getString(R.string.grade_genero, "").trim(' ', ':'), genero.ifEmpty { a.getString(R.string.vod_todos) }, icone = R.drawable.ic_theater_comedy) { escolherGenero(a, aoMudar) })
        itens += Painel.Item(a.getString(R.string.grade_vistos, "").trim(' ', ':'), when (vistos) { 1 -> a.getString(R.string.grade_vistos_so_curto); 2 -> a.getString(R.string.grade_vistos_nao_curto); else -> a.getString(R.string.vod_todos) }, icone = R.drawable.ic_visibility) { escolherVistos(a, aoMudar) }
        if (InfoDosTitulos.prontos) {
            itens += Painel.Item(a.getString(R.string.grade_ano, "").trim(' ', ':'), rotuloAnos.ifEmpty { a.getString(R.string.vod_todos) }, icone = R.drawable.ic_event) { escolherAno(a, aoMudar) }
            itens += Painel.Item(a.getString(R.string.grade_idade, "").trim(' ', ':'), when (val m = idadeMax) {
                null -> a.getString(R.string.vod_todos); 0 -> a.getString(R.string.grade_livre); else -> a.getString(R.string.grade_ate_idade, m) }, icone = R.drawable.ic_child_care) { escolherIdade(a, aoMudar) }
            itens += Painel.Item(a.getString(R.string.celular_pais), InfoDosTitulos.paises.firstOrNull { it.first == pais }?.second ?: a.getString(R.string.vod_todos), icone = R.drawable.ic_language) { escolherPais(a, aoMudar) }
            itens += Painel.Item(a.getString(R.string.grade_nota, "").trim(' ', ':'), if (notaMin > 0) a.getString(R.string.grade_nota_min, notaMin) else a.getString(R.string.grade_qualquer), icone = R.drawable.ic_star) { escolherNota(a, aoMudar) }
        }
        Painel.mostrar(a, a.getString(R.string.celular_filtrar), itens)
    }

    private fun voltar(a: Activity, aoMudar: () -> Unit) { aoMudar(); filtrar(a, aoMudar) }

    private fun escolherGenero(a: Activity, aoMudar: () -> Unit) {
        val itens = listOf(Painel.Item(a.getString(R.string.vod_todos), marcado = genero.isEmpty()) { genero = ""; voltar(a, aoMudar) }) +
            Generos.todosEmOrdem.map { g -> Painel.Item(g, marcado = g == genero) { genero = g; voltar(a, aoMudar) } }
        Painel.mostrar(a, a.getString(R.string.grade_genero, "").trim(' ', ':'), itens)
    }

    private fun escolherAno(a: Activity, aoMudar: () -> Unit) {
        val atual = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val opcoes = mutableListOf<Pair<String, IntRange?>>(a.getString(R.string.vod_todos) to null)
        for (y in atual downTo atual - 2) opcoes += y.toString() to y..y
        val decadaAtual = atual / 10 * 10
        opcoes += "$decadaAtual–${atual - 3}" to decadaAtual..(atual - 3)
        for (d in (decadaAtual - 10) downTo 1990 step 10) opcoes += a.getString(R.string.grade_decada, d) to d..(d + 9)
        opcoes += a.getString(R.string.grade_antes_1990) to 1..1989
        Painel.mostrar(a, a.getString(R.string.grade_ano, "").trim(' ', ':'), opcoes.filter { it.second == null || !it.second!!.isEmpty() }.map { (rotulo, faixa) ->
            Painel.Item(rotulo, marcado = anos == faixa) { anos = faixa; rotuloAnos = if (faixa == null) "" else rotulo; voltar(a, aoMudar) }
        })
    }

    private fun escolherIdade(a: Activity, aoMudar: () -> Unit) {
        val opcoes = listOf<Pair<String, Int?>>(a.getString(R.string.vod_todos) to null, a.getString(R.string.grade_livre) to 0) +
            listOf(10, 12, 14, 16).map { a.getString(R.string.grade_ate_idade, it) to it }
        Painel.mostrar(a, a.getString(R.string.grade_idade, "").trim(' ', ':'), opcoes.map { (rotulo, idade) ->
            Painel.Item(rotulo, marcado = idadeMax == idade) { idadeMax = idade; voltar(a, aoMudar) }
        })
    }

    private fun escolherPais(a: Activity, aoMudar: () -> Unit) {
        val opcoes = listOf<Pair<String?, String>>(null to a.getString(R.string.vod_todos)) + InfoDosTitulos.paises
        Painel.mostrar(a, a.getString(R.string.celular_pais), opcoes.map { (codigo, nome) ->
            Painel.Item(nome, marcado = pais == codigo) { pais = codigo; voltar(a, aoMudar) }
        })
    }

    private fun escolherVistos(a: Activity, aoMudar: () -> Unit) {
        val opcoes = listOf(0 to a.getString(R.string.vod_todos), 1 to a.getString(R.string.grade_vistos_so), 2 to a.getString(R.string.grade_vistos_nao))
        Painel.mostrar(a, a.getString(R.string.grade_vistos, "").trim(' ', ':'), opcoes.map { (n, rotulo) ->
            Painel.Item(rotulo, marcado = vistos == n) { vistos = n; voltar(a, aoMudar) }
        })
    }

    private fun escolherNota(a: Activity, aoMudar: () -> Unit) {
        val opcoes = listOf(0 to a.getString(R.string.grade_qualquer)) + listOf(6, 7, 8).map { it to a.getString(R.string.grade_nota_min, it) }
        Painel.mostrar(a, a.getString(R.string.grade_nota, "").trim(' ', ':'), opcoes.map { (n, rotulo) ->
            Painel.Item(rotulo, marcado = notaMin == n) { notaMin = n; voltar(a, aoMudar) }
        })
    }
}
