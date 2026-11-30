package br.com.saimo.tv.celular

import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.AgendaDeJogos
import br.com.saimo.tv.AgendaDeJogos.Jogo
import br.com.saimo.tv.R
import br.com.saimo.tv.Remote
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Eventos no celular, como no app de sempre: os jogos por quando (ao vivo,
 * em breve, hoje, amanhã, próximos dias), cada um com o escudo dos times, a
 * logo do campeonato, o placar e a logo do canal. Tocar assiste aqui; com a
 * TV conectada pelo Saimo Connect, pergunta onde (na TV ou no celular).
 * Os dados são os mesmos da TV Box ([AgendaDeJogos]); o placar se atualiza a
 * cada minuto com a tela aberta.
 */
@UnstableApi
class CelularEventosActivity : AppCompatActivity() {

    private lateinit var corpo: LinearLayout
    private lateinit var resumo: TextView
    private var atualizando: Job? = null
    private var jogos: List<Jogo>? = null
    private var erro = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.fundoDaTela(context) }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()); v.setPadding(0, b.top, 0, b.bottom); insets
        }
        raiz.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(16), dp(10))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_arrow_back); imageTintList = Ui.tingir(Ui.TEXTO)
                val p = dp(9); setPadding(p, p, p, p); background = Ui.fundo(Ui.CARTAO_FORTE, 20f, context)
                contentDescription = getString(R.string.celular_voltar)
                Ui.tocavel(this); setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                addView(Ui.texto(context, 24f, negrito = true).apply { text = getString(R.string.celular_eventos) })
                resumo = Ui.texto(context, 13f, Ui.SECUNDARIO).apply { text = getString(R.string.vod_carregando) }
                addView(resumo)
            })
        })
        raiz.addView(View(this).apply { setBackgroundColor(Ui.BORDA) }, LinearLayout.LayoutParams(-1, dp(1)))
        corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(28)) }
        raiz.addView(ScrollView(this).apply { addView(corpo); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        montar()
    }

    override fun onStart() {
        super.onStart()
        // Como na TV Box: com a tela aberta, busca de novo a cada minuto (a agenda
        // do monitor, que custa, só a cada três — ver AgendaDeJogos). Fora dela, nada.
        atualizando = lifecycleScope.launch(semDerrubar) {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (Remote.channels.isEmpty()) Remote.loadCached(this@CelularEventosActivity)
                    if (Remote.channels.isEmpty()) Remote.refresh(this@CelularEventosActivity)
                }
            }
            var abrindo = true
            while (isActive) {
                val primeira = abrindo
                abrindo = false
                val lidos = withContext(Dispatchers.IO) { runCatching { AgendaDeJogos.buscar(primeira) }.getOrNull() }
                if (lidos != null) { jogos = lidos; erro = false } else if (jogos == null) erro = true
                montar()
                delay(if (jogos != null) 60_000 else 15_000)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        atualizando?.cancel()
    }

    private fun montar() {
        corpo.removeAllViews()
        val lista = jogos
        if (lista == null) {
            if (erro) vazio(R.drawable.ic_football, getString(R.string.eventos_erro))
            else corpo.addView(ProgressBar(this).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO_CLARO) },
                LinearLayout.LayoutParams(dp(36), dp(36)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(80) })
            return
        }
        val agora = System.currentTimeMillis()
        val hoje = AgendaDeJogos.diaDe(agora)
        val todos = lista.filter { !it.acabou(agora) }
        val restantes = br.com.saimo.tv.FiltroEventos.aplicar(todos).sortedBy { it.inicio }
        filtros(todos)
        val grupos = linkedMapOf<Int, MutableList<Jogo>>()
        for (j in restantes) {
            val g = when {
                j.aoVivo(agora) -> R.string.eventos_ao_vivo
                j.inicio - agora <= 2 * 3_600_000L -> R.string.eventos_em_breve
                AgendaDeJogos.diaDe(j.inicio) == hoje -> R.string.eventos_hoje
                AgendaDeJogos.diaDe(j.inicio) == hoje + 1 -> R.string.eventos_amanha
                else -> R.string.eventos_proximos
            }
            grupos.getOrPut(g) { mutableListOf() } += j
        }
        val vivos = restantes.count { it.aoVivo(agora) }
        resumo.text = resources.getQuantityString(R.plurals.eventos_resumo, restantes.size, restantes.size, vivos)
        if (restantes.isEmpty()) {
            vazio(R.drawable.ic_football, getString(if (todos.isEmpty()) R.string.eventos_nenhum else R.string.eventos_nada_no_filtro)); return
        }
        listOf(R.string.eventos_ao_vivo, R.string.eventos_em_breve, R.string.eventos_hoje, R.string.eventos_amanha, R.string.eventos_proximos).forEach { g ->
            val doGrupo = grupos[g] ?: return@forEach
            corpo.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(20), 0, dp(2))
                if (g == R.string.eventos_ao_vivo) addView(View(context).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.AO_VIVO) }
                }, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) })
                addView(Ui.texto(context, 18f, negrito = true).apply { text = getString(g) })
            })
            doGrupo.forEach { corpo.addView(cartao(it, agora)) }
        }
    }

    /** Duas faixas de pílulas: esporte e campeonato. Tocar filtra; "Todos" limpa. */
    private fun filtros(jogos: List<Jogo>) {
        val f = br.com.saimo.tv.FiltroEventos
        if (jogos.isEmpty()) return
        fun faixa(titulo: String, todosMarcado: Boolean, itens: List<Pair<String, Int>>, marcado: (String) -> Boolean,
                  aoTodos: () -> Unit, aoEscolher: (String) -> Unit) {
            corpo.addView(Ui.texto(this, 13f, Ui.SECUNDARIO).apply { text = titulo; setPadding(dp(2), dp(14), 0, dp(6)) })
            val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun pilula(nome: String, ligado: Boolean, acao: () -> Unit) {
                linha.addView(Ui.texto(this, 14f, if (ligado) 0xFF0B0E14.toInt() else Ui.TEXTO, negrito = ligado).apply {
                    text = nome
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    background = Ui.fundo(if (ligado) Ui.ACENTO else Ui.CARTAO_FORTE, 18f, context)
                    Ui.tocavel(this)
                    setOnClickListener { acao(); montar() }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
            pilula(getString(R.string.eventos_todos), todosMarcado, aoTodos)
            itens.forEach { (nome, n) -> pilula("$nome ($n)", marcado(nome)) { aoEscolher(nome) } }
            corpo.addView(android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; addView(linha)
            })
        }
        val esportes = f.esportes(jogos)
        if (esportes.size > 1 || f.esporte != null) {
            faixa(getString(R.string.eventos_filtro_esporte), f.esporte == null, esportes, { it == f.esporte },
                { f.escolherEsporte(null) }, { f.escolherEsporte(it) })
        }
        val campeonatos = f.campeonatos(jogos)
        if (campeonatos.size > 1 || f.campeonato != null) {
            faixa(getString(R.string.eventos_filtro_campeonato), f.campeonato == null, campeonatos, { it == f.campeonato },
                { f.campeonato = null }, { f.campeonato = it })
        }
    }

    private fun vazio(icone: Int, msg: String) {
        corpo.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(80), dp(24), 0)
            addView(FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.CARTAO_FORTE) }
                addView(ImageView(context).apply { setImageResource(icone); imageTintList = Ui.tingir(Ui.ACENTO) }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(96), dp(96)))
            addView(Ui.texto(context, 15f, Ui.SECUNDARIO).apply { text = msg; gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0) })
        })
    }

    private fun cartao(j: Jogo, agora: Long) = LinearLayout(this).apply {
        val vivo = j.aoVivo(agora)
        orientation = LinearLayout.VERTICAL
        background = Ui.fundo(Ui.CARTAO, 18f, context, if (vivo) 0x99EF4444.toInt() else Ui.BORDA)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }

        // Campeonato e quando.
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(imagem(j.ligaLogo, R.drawable.ic_football, 18, 18))
            addView(Ui.texto(context, 13f, Ui.SECUNDARIO, negrito = true).apply {
                text = j.liga; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(8), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (vivo) addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Ui.fundo(0x26EF4444, 10f, context); setPadding(dp(8), dp(4), dp(10), dp(4))
                addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.AO_VIVO) } }, LinearLayout.LayoutParams(dp(7), dp(7)))
                addView(Ui.texto(context, 11f, 0xFFF87171.toInt(), negrito = true).apply {
                    text = listOf(getString(R.string.celular_connect_ao_vivo), j.tempo).filter { it.isNotBlank() }.joinToString("  "); setPadding(dp(6), 0, 0, 0)
                })
            }) else addView(Ui.texto(context, 12f, Ui.SECUNDARIO, negrito = true).apply {
                text = AgendaDeJogos.quando(context, j.inicio, agora)
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_timer, 0, 0, 0); compoundDrawableTintList = Ui.tingir(Ui.SECUNDARIO); compoundDrawablePadding = dp(4)
                background = Ui.fundo(Ui.CARTAO_FORTE, 10f, context); setPadding(dp(8), dp(4), dp(10), dp(4))
            })
        })

        // Os times e o placar.
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))
            fun time(nome: String, logo: String) = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(imagem(logo, R.drawable.ic_football, 52, 52))
                addView(Ui.texto(context, 14f, negrito = true).apply {
                    text = nome; gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0)
                })
            }
            addView(time(j.casa, j.casaLogo), LinearLayout.LayoutParams(0, -2, 1f))
            addView(Ui.texto(context, if (j.placar.isNotBlank()) 24f else 18f, if (vivo) 0xFFF87171.toInt() else if (j.placar.isNotBlank()) Ui.TEXTO else Ui.FRACO, negrito = true).apply {
                text = j.placar.ifBlank { "X" }; gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(90), -2))
            addView(time(j.fora, j.foraLogo), LinearLayout.LayoutParams(0, -2, 1f))
        })

        // O canal.
        addView(View(context).apply { setBackgroundColor(Ui.BORDA) }, LinearLayout.LayoutParams(-1, dp(1)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
            addView(imagem(j.canal?.logo.orEmpty(), R.drawable.ic_live_tv, 44, 28))
            addView(Ui.texto(context, 14f, if (j.canal != null) Ui.TEXTO else Ui.FRACO, negrito = true).apply {
                text = j.canal?.name ?: getString(R.string.celular_cx_sem_canal); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(10), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (j.canal != null) addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_cast); contentDescription = getString(R.string.celular_transmitir)
                imageTintList = Ui.tingir(if (ConnectCliente.conectado) Ui.ACENTO else Ui.SECUNDARIO)
                val p = dp(8); setPadding(p, p, p, p)
                Ui.tocavel(this); setOnClickListener { TransmitirParaTv.transmitir(this@CelularEventosActivity, TransmitirParaTv.Conteudo.Canal(j.canal.name)) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(6) })
            if (j.canal != null) addView(Ui.texto(context, 13f, Ui.sobre(if (vivo) Ui.AO_VIVO else Ui.ACENTO), negrito = true).apply {
                text = getString(R.string.celular_cx_assistir)
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_play, 0, 0, 0); compoundDrawableTintList = Ui.tingir(Ui.sobre(if (vivo) Ui.AO_VIVO else Ui.ACENTO)); compoundDrawablePadding = dp(4)
                background = Ui.fundo(if (vivo) Ui.AO_VIVO else Ui.ACENTO, 16f, context); setPadding(dp(10), dp(6), dp(14), dp(6))
            })
        })
        if (j.canal != null) { Ui.tocavel(this); setOnClickListener { abrir(j) } }
    }

    private fun abrir(j: Jogo) = abrirJogoDaAgenda(this, j)

    private fun imagem(url: String, reserva: Int, largura: Int, altura: Int) = FrameLayout(this).apply {
        val icone = ImageView(context).apply { setImageResource(reserva); imageTintList = Ui.tingir(Ui.FRACO) }
        addView(icone, FrameLayout.LayoutParams(dp(minOf(largura, altura) * 2 / 3), dp(minOf(largura, altura) * 2 / 3), Gravity.CENTER))
        if (url.isNotBlank()) addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            load(url) { crossfade(true); listener(onSuccess = { _, _ -> icone.visibility = View.GONE }) }
        }, FrameLayout.LayoutParams(-1, -1))
        layoutParams = LinearLayout.LayoutParams(dp(largura), dp(altura))
    }

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
}


/** Com a TV conectada: na TV ou aqui. Sem ela: aqui. (Usado pela tela de Eventos e pela prateleira da aba TV.) */
@UnstableApi
internal fun abrirJogoDaAgenda(a: androidx.appcompat.app.AppCompatActivity, j: Jogo) {
    val canal = j.canal ?: return
    val tv = ConnectCliente.tv
    if (!ConnectCliente.conectado || tv == null) { assistirCanalAqui(a, canal.name); return }
    AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert)
        .setTitle(R.string.celular_cx_onde_assistir)
        .setMessage(a.getString(R.string.celular_cx_onde_assistir_d, j.titulo, canal.name))
        .setPositiveButton(a.getString(R.string.celular_cx_na_tv, tv.nome)) { _, _ ->
            ConnectCliente.sintonizar(canal.name)
            Toast.makeText(a, a.getString(R.string.celular_cx_sintonizando, canal.name, tv.nome), Toast.LENGTH_LONG).show()
        }
        .setNegativeButton(R.string.celular_cx_no_celular_btn) { _, _ -> assistirCanalAqui(a, canal.name) }
        .setNeutralButton(R.string.celular_cancelar, null)
        .show()
}

@UnstableApi
internal fun assistirCanalAqui(a: androidx.appcompat.app.AppCompatActivity, nome: String) {
    val canais = br.com.saimo.tv.MinhasListas.somar(Remote.channels, false)
    val i = canais.indexOfFirst { it.name == nome }
    if (i < 0) { Toast.makeText(a, R.string.celular_cx_sem_canal, Toast.LENGTH_SHORT).show(); return }
    CanaisDaPessoa.abrir(a, nome) {
        CanaisNoAr.lista = canais
        a.startActivity(Intent(a, CelularPlayerActivity::class.java).putExtra(CelularPlayerActivity.EXTRA_INDICE, i))
    }
}
