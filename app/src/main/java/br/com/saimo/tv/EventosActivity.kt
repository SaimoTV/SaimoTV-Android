package br.com.saimo.tv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.AgendaDeJogos.Jogo
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Os jogos de hoje e dos próximos dias que passam em algum canal da lista.
 *
 * Duas fontes: a agenda do Saimo (eventos-extra.json) diz em que canal cada
 * jogo passa; os placares da ESPN dizem se já começou, o placar e o tempo de
 * jogo, e trazem escudos melhores. Nenhum site de streaming de terceiros é
 * consultado. Só entra jogo que tem canal — sem canal não há o que
 * assistir —, e jogo encerrado sai.
 *
 * As fileiras são por quando: ao vivo agora, começa em breve, hoje mais tarde,
 * amanhã e próximos dias. Com a tela aberta, o placar se atualiza sozinho.
 */
@UnstableApi
class EventosActivity : TelaComMenu() {
    override val aba = Aba.EVENTOS


    private lateinit var filas: RecyclerView
    private lateinit var destaque: Destaque
    private val adaptador by lazy { Inicio.Adapter(escopo = lifecycleScope, aoFocar = { destaque.mostrar(it) }) }
    private var montou = false
    private var atualizando: Job? = null
    private var ultimos: List<Jogo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pagina)
        filas = findViewById(R.id.inicioFilas)
        filas.layoutManager = Inicio.Filas(this)
        filas.adapter = adaptador
        destaque = Destaque(this, lifecycleScope, findViewById<ImageView>(R.id.inicioFundo),
            findViewById(R.id.inicioTitulo), findViewById(R.id.inicioMeta), findViewById(R.id.inicioSinopse))
        findViewById<TextView>(R.id.paginaNome).visibility = View.GONE
        destaque.padrao(getString(R.string.menu_eventos), getString(R.string.vod_carregando))
    }

    override fun onStart() {
        super.onStart()
        // O placar anda: enquanto a tela está aberta, busca de novo a cada minuto
        // (a agenda do monitor, que custa, só a cada três — ver [doMonitor]).
        // Fora da tela (onStop) nada é buscado.
        atualizando = lifecycleScope.launch(semDerrubar) {
            // A tela não depende do Ao vivo ter sido aberto: sem canais na
            // memória (app reaberto direto aqui, TV Box ainda lendo o disco),
            // lê a lista guardada; sem ela, baixa.
            withContext(Dispatchers.IO) {
                runCatching {
                    if (Remote.channels.isEmpty()) Remote.loadCached(this@EventosActivity)
                    if (Remote.channels.isEmpty()) Remote.refresh(this@EventosActivity)
                }
            }
            // Sem nenhuma lista (nem do Saimo nem da pessoa) não há canal para
            // os jogos: mostra o estado vazio, com os botões de adicionar lista.
            esconderVazio()
            var abrindo = true
            while (isActive) {
                val primeira = abrindo
                abrindo = false
                val jogos = withContext(Dispatchers.IO) { runCatching { AgendaDeJogos.buscar(primeira) }.getOrNull() }
                if (jogos == null && !montou) {
                    destaque.padrao(getString(R.string.menu_eventos), getString(R.string.eventos_erro))
                } else if (jogos != null) mostrar(jogos)
                // Sem nada na tela, tenta de novo logo; com jogos, a cada minuto.
                delay(if (montou) 60_000 else 15_000)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        atualizando?.cancel()
    }

    // MARK: - Tela

    private fun mostrar(jogos: List<Jogo>) {
        if (isFinishing || isDestroyed) return
        ultimos = jogos
        val agora = System.currentTimeMillis()
        val hoje = AgendaDeJogos.diaDe(agora)
        val todosVivos = jogos.filter { !it.acabou(agora) }
        val vivos = FiltroEventos.aplicar(todosVivos).sortedBy { it.inicio }
        val grupos = linkedMapOf<Int, MutableList<Jogo>>()
        for (j in vivos) {
            val grupo = when {
                j.aoVivo(agora) -> R.string.eventos_ao_vivo
                j.inicio - agora <= 2 * 3_600_000L -> R.string.eventos_em_breve
                AgendaDeJogos.diaDe(j.inicio) == hoje -> R.string.eventos_hoje
                AgendaDeJogos.diaDe(j.inicio) == hoje + 1 -> R.string.eventos_amanha
                else -> R.string.eventos_proximos
            }
            grupos.getOrPut(grupo) { mutableListOf() } += j
        }
        val ordem = listOf(R.string.eventos_ao_vivo, R.string.eventos_em_breve, R.string.eventos_hoje,
            R.string.eventos_amanha, R.string.eventos_proximos)
        val jogosDaLista = ordem.mapNotNull { g ->
            grupos[g]?.let { Inicio.Fila(getString(g), it.map { j -> cartao(j, agora) }, Inicio.Tipo.EVENTO) }
        }
        val lista = jogosDaLista + filtros(todosVivos)
        if (todosVivos.isEmpty()) {
            destaque.padrao(getString(R.string.menu_eventos), getString(R.string.eventos_nenhum))
            adaptador.trocar(emptyList())
            return
        }
        if (!montou) {
            val aoVivo = vivos.count { it.aoVivo(agora) }
            destaque.padrao(getString(R.string.menu_eventos),
                resources.getQuantityString(R.plurals.eventos_resumo, vivos.size, vivos.size, aoVivo))
        }
        adaptador.trocar(lista)
        if (!montou) {
            montou = true
            focarQuandoPronto {
                filas.findViewHolderForAdapterPosition(0)?.itemView
                    ?.findViewById<RecyclerView>(R.id.filaCapas)?.getChildAt(0)
            }
        }
    }

    /** As fileiras de filtro (esporte e campeonato), embaixo dos jogos. */
    private fun filtros(jogos: List<Jogo>): List<Inicio.Fila> {
        if (jogos.isEmpty()) return emptyList()
        fun chip(nome: String, qtd: Int?, marcado: Boolean, acao: () -> Unit) = Inicio.Cartao(
            titulo = if (qtd == null) nome else "$nome ($qtd)", capa = "", inicial = nome.take(1),
            icone = if (marcado) R.drawable.ic_check else R.drawable.ic_football,
            cor = if (marcado) 0xFF00E3FF.toInt() else 0xFF334155.toInt(),
        ) { acao(); mostrar(ultimos) }
        val esportes = FiltroEventos.esportes(jogos)
        val campeonatos = FiltroEventos.campeonatos(jogos)
        val filas = mutableListOf<Inicio.Fila>()
        if (esportes.size > 1 || FiltroEventos.esporte != null) {
            filas += Inicio.Fila(getString(R.string.eventos_filtro_esporte),
                listOf(chip(getString(R.string.eventos_todos), null, FiltroEventos.esporte == null) { FiltroEventos.escolherEsporte(null) }) +
                    esportes.map { (e, n) -> chip(e, n, FiltroEventos.esporte == e) { FiltroEventos.escolherEsporte(e) } },
                Inicio.Tipo.SECAO)
        }
        if (campeonatos.size > 1 || FiltroEventos.campeonato != null) {
            filas += Inicio.Fila(getString(R.string.eventos_filtro_campeonato),
                listOf(chip(getString(R.string.eventos_todos), null, FiltroEventos.campeonato == null) { FiltroEventos.campeonato = null }) +
                    campeonatos.map { (c, n) -> chip(c, n, FiltroEventos.campeonato == c) { FiltroEventos.campeonato = c } },
                Inicio.Tipo.SECAO)
        }
        return filas
    }

    private fun cartao(j: Jogo, agora: Long): Inicio.Cartao {
        val aoVivo = j.aoVivo(agora)
        val quando = AgendaDeJogos.quando(this, j.inicio, agora)
        val selo = if (aoVivo) listOf(getString(R.string.radio_ao_vivo), j.placar).filter { it.isNotBlank() }.joinToString("  ")
                   else quando
        val meta = listOf(j.liga,
            if (aoVivo) listOf(getString(R.string.radio_ao_vivo), j.placar, j.tempo).filter { it.isNotBlank() }.joinToString(" ")
            else quando,
        ).filter { it.isNotBlank() }.joinToString("  ·  ")
        return Inicio.Cartao(
            titulo = j.titulo, capa = "", inicial = j.casa.take(1),
            subtitulo = listOf(j.canal?.name ?: "Sem canal", j.liga).filter { it.isNotBlank() }.joinToString(" · "),
            colagem = listOf(j.casaLogo, j.foraLogo, j.ligaLogo),
            selo = selo, seloAoVivo = aoVivo,
            meta = meta,
            sinopse = if (j.canal != null) getString(R.string.eventos_dica, j.canal.name) else "Sem canal",
        ) {
            if (j.canal == null) android.widget.Toast.makeText(this, "Sem canal", android.widget.Toast.LENGTH_SHORT).show()
            else startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CANAL, j.canal.name))
        }
    }

}
