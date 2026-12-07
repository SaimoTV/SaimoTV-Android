package br.com.saimo.tv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A tela inicial.
 *
 * Antes eram dois cartões — TV ou filmes — e só depois de escolher se via
 * alguma coisa. Agora é o que toda TV faz: um menu no topo, o título focado em
 * destaque com a imagem dele ao fundo, e fileiras — o que a pessoa estava
 * vendo, os canais ao vivo agora, os favoritos e as novidades. Tudo a um OK.
 *
 * Continua sendo a tela que o sistema abre (o nome da classe é o que o
 * launcher guarda), e é ela que atende os links `saimo://` da tela inicial da
 * TV e da busca por voz.
 */
@UnstableApi
class EscolhaActivity : TelaComMenu(), Connect.Listener {

    override val aba = Aba.INICIO
    override fun aoFocarMenu() = cabecalhoPadrao()
    override val aoMenuInicio: (() -> Unit) = { focarPrimeiro() }


    private lateinit var status: TextView
    private lateinit var filas: RecyclerView
    private lateinit var fundo: ImageView
    private lateinit var titulo: TextView
    private lateinit var meta: TextView
    private lateinit var sinopse: TextView
    private val atualizacao by lazy { OfertaDeAtualizacao(this) { mostrarStatus(it) } }
    private var jaIniciou = false
    private val handler = Handler(Looper.getMainLooper())
    private val hora = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
    private var ultimoVoltar = 0L
    private var abertura: Abertura? = null
    private val depoisDaAbertura = mutableListOf<() -> Unit>()

    private val adaptador by lazy {
        Inicio.Adapter(escopo = lifecycleScope, capaDe = { t, s -> Generos.capa(t, s) },
            aoFocar = { mostrarDestaque(it) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_escolha)
        status = findViewById(R.id.escolhaStatus)
        filas = findViewById(R.id.inicioFilas)
        fundo = findViewById(R.id.inicioFundo)
        titulo = findViewById(R.id.inicioTitulo)
        meta = findViewById(R.id.inicioMeta)
        sinopse = findViewById(R.id.inicioSinopse)

        filas.layoutManager = Inicio.Filas(this)
        filas.adapter = adaptador
        filas.setItemViewCacheSize(4)
        cabecalhoPadrao()

        // A abertura entra antes de tudo e a tela carrega por baixo dela.
        if (Abertura.deveMostrar(intent, savedInstanceState)) {
            // Fica guardada depois de acabar: a soltura da tecla que pulou
            // ainda passa por ela.
            abertura = Abertura(this) {
                depoisDaAbertura.toList().forEach { it() }
                depoisDaAbertura.clear()
            }.also { it.mostrar() }
        }

        lifecycleScope.launch(semDerrubar) {
            // Ler 990 canais do disco leva segundos num TV Box fraco: fora da
            // linha da tela, para ela aparecer já.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (Remote.channels.isEmpty()) Remote.loadCached(this@EscolhaActivity)
            }
            montarFilas()
            Epg.carregarCache(this@EscolhaActivity)
            montarFilas()
            // Primeira abertura (ou cache apagado): os endereços já estão ativos,
            // então baixa as listas sem a pessoa digitar nada.
            if (Remote.channels.isEmpty() && Enderecos.canais != null) {
                Listas.recarregar(this@EscolhaActivity.applicationContext)
                aoMudarListas()
            }
        }

        // A versão nova é oferecida aqui, antes de qualquer vídeo começar.
        filas.postDelayed({
            quandoAberturaAcabar { if (!isFinishing && Painel.dialogVisivel() == null) atualizacao.ofertar() }
        }, 2_500)
        lifecycleScope.launch(semDerrubar) { CanalNaTv.publicar(applicationContext) }

        val veioDeLink = intent?.action == Intent.ACTION_VIEW || intent?.action == Intent.ACTION_SEARCH
        atenderLink(intent)
        // "Ir direto ao último canal", escolhido em Ajustes: esta tela fica por
        // baixo, e VOLTAR do canal cai nela.
        // Com 2 ou mais perfis, a partida pergunta quem está assistindo; escolhido o
        // perfil, esta tela recomeça (com o extra) e segue para o último canal se for o caso.
        val depoisDoPerfil = intent?.getBooleanExtra(PerfisActivity.EXTRA_DEPOIS_DO_PERFIL, false) == true
        // Sem conta e sem ter escolhido "entrar sem login": primeiro as boas-vindas.
        fun seguirPartida() {
            if (savedInstanceState == null && !veioDeLink && !depoisDoPerfil && Perfis.deveEscolherAoAbrir()) {
                quandoAberturaAcabar {
                    if (!isFinishing) startActivity(Intent(this, PerfisActivity::class.java)
                        .putExtra(PerfisActivity.EXTRA_OBRIGATORIA, true))
                }
            } else if (savedInstanceState == null && !veioDeLink && Preferencias.abrirEm == "canal" &&
                Preferencias.ultimoCanal != null) {
                quandoAberturaAcabar { if (!isFinishing) startActivity(Intent(this, MainActivity::class.java)) }
            }
        }
        if (savedInstanceState == null && !veioDeLink && !depoisDoPerfil && BoasVindas.precisa(this)) {
            quandoAberturaAcabar { if (!isFinishing) BoasVindas.mostrar(this) { seguirPartida() } }
        } else {
            seguirPartida()
        }
    }

    override fun aoMudarListas() {
        lifecycleScope.launch(semDerrubar) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Remote.loadCached(this@EscolhaActivity) }
            Epg.carregarCache(this@EscolhaActivity)
            montarFilas()
        }
    }

    /** Roda já, ou assim que a abertura sair de cena. */
    private fun quandoAberturaAcabar(acao: () -> Unit) {
        if (abertura?.ativa == true) depoisDaAbertura += acao else acao()
    }

    private fun cabecalhoPadrao() {
        painelDestaque.padrao(saudacao(), getString(R.string.escolha_titulo))
        sinopse.text = getString(if (Vr.ativo) R.string.vr_inicio_dica else R.string.inicio_dica)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        atenderLink(intent)
    }

    override fun onStart() {
        super.onStart()
        if (jaIniciou) {
            atualizacao.retomarSePendente()
            // Voltando do player ou da ficha: o "continuar" mudou. O guia pode
            // ter saído da memória com o app em segundo plano.
            lifecycleScope.launch(semDerrubar) {
                Epg.carregarCache(this@EscolhaActivity)
                montarFilas()
            }
        }
        jaIniciou = true
    }

    private var addonsVersaoVista = AddonsStore.versao.value

    // A sincronia da Conta Saimo terminou: o "Continuar assistindo" e os
    // favoritos trazidos de outro aparelho aparecem sem precisar sair da tela.
    private var sincronizadaVista = Conta.estado.sincronizadaEm
    private val aoSincronizar: (Conta.Estado) -> Unit = { e ->
        if (!e.sincronizando && e.erro == null && e.sincronizadaEm > sincronizadaVista) {
            sincronizadaVista = e.sincronizadaEm
            runOnUiThread { lifecycleScope.launch(semDerrubar) { montarFilas() } }
        }
    }

    override fun onResume() {
        super.onResume()
        Connect.listener = this
        Connect.notificarMudancaDeEstado()
        val atual = AddonsStore.versao.value
        val sincronizou = Conta.estado.sincronizadaEm > sincronizadaVista
        if (sincronizou) sincronizadaVista = Conta.estado.sincronizadaEm
        if (atual != addonsVersaoVista || sincronizou) {
            addonsVersaoVista = atual
            lifecycleScope.launch(semDerrubar) { montarFilas() }
        }
        Conta.assinar(aoSincronizar)
    }

    override fun onPause() {
        super.onPause()
        Conta.cancelar(aoSincronizar)
        if (Connect.listener === this) Connect.listener = null
    }

    override fun obterEstado(): org.json.JSONObject = org.json.JSONObject().apply {
        put("t", "state")
        put("mode", "idle")
        put("screen", "home")
        put("channel", "")
        put("playing", false)
        put("multi", false)
        put("active", 0)
        put("screens", org.json.JSONArray())
    }

    override fun sintonizarCanal(nome: String, metade: Int?) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CANAL, nome))
    }

    override fun simularTecla(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                val focado = currentFocus
                if (focado == null || !filas.hasFocus()) {
                    MenuGlobal.focar(barraMenu, Aba.INICIO)
                    return true
                }
                val proximo = focado.focusSearch(View.FOCUS_UP)
                if (proximo != null && proximo !== focado) {
                    proximo.requestFocus(View.FOCUS_UP)
                    return true
                }
                MenuGlobal.focar(barraMenu, Aba.INICIO)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                val focado = currentFocus
                if (focado == null || MenuGlobal.temFoco(barraMenu)) {
                    focarPrimeiro()
                    return true
                }
                val proximo = focado.focusSearch(View.FOCUS_DOWN)
                if (proximo != null && proximo !== focado) {
                    proximo.requestFocus(View.FOCUS_DOWN)
                    return true
                }
                filas.smoothScrollBy(0, 250)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val focado = currentFocus ?: return false
                val proximo = focado.focusSearch(View.FOCUS_LEFT)
                if (proximo != null && proximo !== focado) {
                    proximo.requestFocus(View.FOCUS_LEFT)
                    return true
                }
                return false
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val focado = currentFocus ?: return false
                val proximo = focado.focusSearch(View.FOCUS_RIGHT)
                if (proximo != null && proximo !== focado) {
                    proximo.requestFocus(View.FOCUS_RIGHT)
                    return true
                }
                return false
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                val focado = currentFocus
                if (focado != null) {
                    focado.performClick()
                    return true
                }
                return false
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                val now = android.os.SystemClock.uptimeMillis()
                val event = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
                onKeyDown(keyCode, event)
                return true
            }
        }
        val now = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        dispatchKeyEvent(KeyEvent(now, now + 10, KeyEvent.ACTION_UP, keyCode, 0))
        return true
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        abertura?.liberar()
        super.onDestroy()
    }

    private fun abrirAoVivo() {
        startActivity(Intent(this, MainActivity::class.java))
    }

    private fun focarPrimeiro(tentativas: Int = 10) {
        filas.scrollToPosition(0)
        filas.post {
            val fileira = filas.findViewHolderForAdapterPosition(0)?.itemView
            val capas = fileira?.findViewById<RecyclerView>(R.id.filaCapas)
            if (capas?.getChildAt(0)?.requestFocus() == true) return@post
            // A fileira ainda não desenhou as capas: tenta de novo no próximo
            // quadro, em vez de largar o foco no menu.
            if (tentativas > 0) filas.postDelayed({ focarPrimeiro(tentativas - 1) }, 60)
            else if (vazioVisivel()) focarBotaoDoVazio()
            else MenuGlobal.focar(barraMenu, Aba.INICIO)
        }
    }

    // MARK: - Fileiras

    private var primeiraVez = true
    private val abertaEm = System.currentTimeMillis()

    private suspend fun montarFilas() {
        // O que é local (continuar, ao vivo, favoritos) entra antes das fichas:
        // ler as fichas (3,7 MB) leva até 2 s num TV Box lento, e a tela
        // ficava vazia esse tempo todo. As capas dos destaques chegam depois.
        if (!Generos.prontos) {
            val locais = listOfNotNull(continuar(), aoVivo(), favoritos())
            if (locais.isNotEmpty()) mostrarFilas(locais)
            Generos.carregar(this)
        }
        val lista = mutableListOf<Inicio.Fila>()
        continuar()?.let { lista += it }
        aoVivo()?.let { lista += it }
        favoritos()?.let { lista += it }
        for (fila in Destaques.filas(this)) {
            val cartoes = fila.itens.map { cartaoDe(it) }
            if (cartoes.isNotEmpty()) lista += Inicio.Fila(fila.titulo, cartoes)
        }
        if (AddonsStore.temAtivo()) {
            for (fila in AddonsService.carregarFilasCatalogo(this)) {
                if (fila.cartoes.isNotEmpty()) lista += fila
            }
        }
        addonsVersaoVista = AddonsStore.versao.value
        mostrarFilas(lista)
    }

    private fun mostrarFilas(lista: List<Inicio.Fila>) {
        if (isFinishing || isDestroyed) return
        if (lista.isEmpty()) {
            val temFonte = Enderecos.temAlgum || MinhasListas.todas().isNotEmpty() || AddonsStore.temAtivo()
            mostrarVazio(getString(if (temFonte) R.string.vazio_falhou else R.string.vazio_inicio))
            cabecalhoPadrao()
            // Atrás da abertura animada o foco não chega; quando ela sai, vai ao botão.
            quandoAberturaAcabar { focarBotaoDoVazio() }
        } else esconderVazio()
        // Refazer as fileiras recria as capas e o foco escaparia para o menu.
        // Nos primeiros segundos (a pessoa ainda não mexeu), ele volta à
        // primeira capa; depois disso, fica onde a pessoa deixou.
        val devolver = primeiraVez || (filas.hasFocus() && System.currentTimeMillis() - abertaEm < 8_000)
        adaptador.trocar(lista)
        if (devolver) {
            primeiraVez = false
            filas.post { focarPrimeiro() }
        }
    }

    private fun continuar(): Inicio.Fila? {
        val itens = Progresso.emAndamento(this).take(40)
        if (itens.isEmpty()) return null
        return Inicio.Fila(getString(R.string.vod_continuar), itens.map { a ->
            val alvo = a.endereco?.alvo
            Inicio.Cartao(
                titulo = a.rotulo,
                capa = "",
                inicial = a.titulo.take(1).uppercase(),
                progresso = a.fracao,
                procurarCapa = a.serie,
                nomeDaCapa = a.titulo,
                alvo = alvo,
                aoMenu = {
                    Painel.mostrar(this, a.rotulo, listOfNotNull(
                        alvo?.let { Painel.Item(getString(R.string.inicio_abrir_ficha), icone = R.drawable.ic_info) { FichaActivity.abrir(this, it) } },
                        Painel.Item(getString(R.string.inicio_remover_continuar)) {
                            Progresso.esquecer(this, a)
                            lifecycleScope.launch(semDerrubar) { montarFilas() }
                        }))
                },
                aoRemover = {
                    Progresso.esquecer(this, a)
                    lifecycleScope.launch(semDerrubar) { montarFilas() }
                },
            ) {
                if (alvo != null) {
                    val (t, e) = if (a.terminado) a.temporada to a.episodio + 1 else a.temporada to a.episodio
                    PlayerActivity.abrir(this, alvo, t, e)
                } else {
                    BuscaActivity.abrir(this, Generos.semAno(a.titulo))
                }
            }
        })
    }

    /** Os canais favoritos — ou os abertos — com o que passa agora. */
    private fun aoVivo(): Inicio.Fila? {
        val todos = MinhasListas.somar(Remote.channels, false)
        if (todos.isEmpty()) return null
        val ultimo = todos.firstOrNull { it.name == Preferencias.ultimoCanal }
        val favoritos = todos.filter { Favorites.contains(it.name) }
        val escolhidos = (listOfNotNull(ultimo) + favoritos.ifEmpty {
            // Sem favoritos: a TV aberta; e, se a lista não tem (as listas da
            // própria pessoa), os primeiros canais dela.
            todos.filter { Categorias.de(it) == "TV Aberta" }.ifEmpty { todos }
        }).distinct().take(16)
        val agora = System.currentTimeMillis()
        return Inicio.Fila(getString(R.string.inicio_ao_vivo_agora), escolhidos.map { canal ->
            val programa = Epg.nowNext(canal.name, agora)?.first
            Inicio.Cartao(
                titulo = canal.name,
                capa = canal.logo.orEmpty(),
                inicial = canal.name.take(1).uppercase(),
                progresso = programa?.progress(agora),
                subtitulo = programa?.title,
            ) {
                startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_CANAL, canal.name))
            }
        }, Inicio.Tipo.LARGO)
    }

    private fun favoritos(): Inicio.Fila? {
        val itens = VodFavoritos.lista(this)
        if (itens.isEmpty()) return null
        return Inicio.Fila(getString(R.string.vod_favoritos), itens.map { item ->
            val alvo = Alvo(item.titulo, item.serie, item.letra, item.ano)
            Inicio.Cartao(
                titulo = item.nomeCompleto, capa = "", inicial = item.titulo.take(1).uppercase(),
                procurarCapa = item.serie, alvo = alvo,
                aoMenu = { alternarFavorito(alvo) },
            ) {
                // Nome e tipo do acervo (o favorito pode ter vindo de outro aparelho com o ano no nome).
                lifecycleScope.launch(semDerrubar) {
                    val certo = VodFavoritos.casar(this@EscolhaActivity, listOf(item)).first()
                    FichaActivity.abrir(this@EscolhaActivity, Alvo(certo.titulo, certo.serie, certo.letra, certo.ano))
                }
            }
        })
    }

    private fun cartaoDe(item: Destaques.Item): Inicio.Cartao {
        val alvo = Alvo(item.titulo, item.serie, item.letra, item.ano,
            colecao = if (item.daColecao) item.colecao else "")
        return Inicio.Cartao(
            titulo = item.titulo, capa = item.capa, inicial = item.titulo.take(1).uppercase(), trailer = item.trailer,
            progresso = if (item.serie) null else Progresso.fracao(this, Progresso.chaveFilme(item.titulo)),
            alvo = alvo,
            aoMenu = if (item.daColecao) null else ({ alternarFavorito(alvo) }),
        ) { FichaActivity.abrir(this, alvo) }
    }

    private fun alternarFavorito(alvo: Alvo) {
        val marcado = VodFavoritos.alternar(this, VodFavoritos.Item(alvo.titulo, alvo.serie, alvo.letra, alvo.ano))
        Toast.makeText(this, if (marcado) R.string.vod_ficha_favorito else R.string.inicio_desfavoritar,
            Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(semDerrubar) { montarFilas() }
    }

    // MARK: - Destaque

    private val painelDestaque by lazy { Destaque(this, lifecycleScope, fundo, titulo, meta, sinopse) { it.aoEscolher() } }

    private fun mostrarDestaque(cartao: Inicio.Cartao) = painelDestaque.mostrar(cartao)

    // MARK: - Teclas

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Durante a abertura qualquer tecla pula, e nenhuma chega às fileiras.
        if (abertura?.tecla(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_TV -> { abrirAoVivo(); return true }
            KeyEvent.KEYCODE_SEARCH -> { BuscaActivity.abrir(this); return true }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                // Primeiro VOLTAR sobe para o menu; o segundo, de lá, pede
                // confirmação — sair do app sem querer é o erro mais comum.
                if (!MenuGlobal.temFoco(barraMenu)) {
                    filas.scrollToPosition(0)
                    MenuGlobal.focar(barraMenu, Aba.INICIO)
                    return true
                }
                val agora = System.currentTimeMillis()
                if (agora - ultimoVoltar > 2_500) {
                    ultimoVoltar = agora
                    Toast.makeText(this, R.string.inicio_sair, Toast.LENGTH_SHORT).show()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /**
     * Link vindo de fora do app: o "Continuar assistindo" e a fileira do
     * Saimo na tela inicial, e a busca por voz do sistema.
     */
    private fun atenderLink(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> {
                if (intent.data?.host == "inicio") return
                Links.abrir(this, intent.data)
                intent.data = null
            }
            Intent.ACTION_SEARCH -> {
                val termo = intent.getStringExtra(android.app.SearchManager.QUERY)?.trim().orEmpty()
                if (termo.isNotEmpty()) BuscaActivity.abrir(this, termo)
                intent.action = null
            }
        }
    }

    /** "Boa noite" às dez da noite: a abertura fala como gente. */
    private fun saudacao(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return getString(when (h) {
            in 5..11 -> R.string.escolha_bom_dia
            in 12..17 -> R.string.escolha_boa_tarde
            else -> R.string.escolha_boa_noite
        })
    }

    private fun mostrarStatus(texto: String) {
        status.text = texto
        status.visibility = View.VISIBLE
    }

    companion object {
        /** Volta à tela inicial, fechando o que estiver por cima dela. */
        fun voltar(context: Context) = context.startActivity(Intent(context, EscolhaActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
