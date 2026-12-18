package br.com.saimo.tv.celular

import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.Channel
import br.com.saimo.tv.Epg
import br.com.saimo.tv.Faixas
import br.com.saimo.tv.Favorites
import br.com.saimo.tv.Painel
import br.com.saimo.tv.Playback
import br.com.saimo.tv.Preferencias
import br.com.saimo.tv.R
import br.com.saimo.tv.SaimoRenderersFactory
import br.com.saimo.tv.Upscaling
import kotlin.math.abs

/**
 * Canal ao vivo em tela cheia no celular.
 *
 * Fonte que não abre em 15 s, ou que dá erro, passa para a seguinte do canal
 * (como no TV Box); a que já tocava e tropeçou é reaberta antes de trocar.
 * Toque mostra ou esconde os controles; deslizar para cima ou para baixo
 * troca de canal. Ao sair do app com o vídeo tocando, vira janelinha.
 */
@UnstableApi
class CelularPlayerActivity : AppCompatActivity(), br.com.saimo.tv.Carro.PausaAoDirigir {

    override fun pausarAoDirigir() { if (::player.isInitialized) player.pause() }

    private lateinit var player: ExoPlayer
    private lateinit var video: PlayerView
    private lateinit var controles: LinearLayout
    private lateinit var nome: TextView
    private lateinit var programa: TextView
    private lateinit var carregando: ProgressBar
    private lateinit var aviso: LinearLayout
    private lateinit var avisoTexto: TextView
    private lateinit var estrela: ImageView
    private lateinit var fontes: ImageView

    private val handler = Handler(Looper.getMainLooper())
    private var canais: List<Channel> = emptyList()
    private var indice = 0
    private var fonte = 0
    /** Fonte em que a tentativa começou: a troca automática dá a volta até ela. */
    private var fonteInicial = 0
    private var tocou = false
    private var retomadas = 0

    private val esconder = Runnable { mostrarControles(false) }

    /// Tempo de uso ao vivo: a cada 15 s enquanto toca (o filme conta no PlayerActivity).
    private val contarUso = object : Runnable {
        override fun run() {
            br.com.saimo.tv.Estatisticas.tocando(this@CelularPlayerActivity, ::player.isInitialized && player.isPlaying)
            handler.postDelayed(this, 15_000)
        }
    }
    private var aoTocar: View.OnTouchListener? = null

    /** Fonte que não abriu no prazo: a seguinte. */
    private val prazo = Runnable {
        if (!tocou) proximaFonte()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        br.com.saimo.tv.CorDoVideo.preparar(window)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        canais = CanaisNoAr.lista
        if (canais.isEmpty()) { finish(); return }
        indice = intent.getIntExtra(EXTRA_INDICE, 0).coerceIn(0, canais.lastIndex)
        setContentView(montarTela())
        telaCheia()
        player = ExoPlayer.Builder(this)
            .setRenderersFactory(SaimoRenderersFactory(this))
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(8_000, 25_000, 1_200, 2_500)
                .setTargetBufferBytes(32 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build())
            .build().apply {
                playWhenReady = true
                addListener(ouvinte)
            }
        Upscaling.aplicar(player)
        video.player = player
        receptorJanelinha = br.com.saimo.tv.Janelinha.ouvirPausa(this) {
            if (player.isPlaying) player.pause() else player.play()
        }
        tocar(indice)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        br.com.saimo.tv.Janelinha.soltar(this, receptorJanelinha)
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        // Fora da janelinha, tela apagada ou outro app: o canal para (ao vivo não pausa, encerra).
        if (!isInPictureInPictureMode && ::player.isInitialized) player.pause()
    }

    override fun onStart() {
        super.onStart()
        br.com.saimo.tv.Brilho.aplicar(this)
        if (::player.isInitialized && !player.isPlaying) player.play()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ entra sozinho (setAutoEnterEnabled); antes disso, aqui.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && ::player.isInitialized && player.isPlaying) entrarNaJanelinha()
    }

    private var receptorJanelinha: android.content.BroadcastReceiver? = null

    private fun atualizarJanelinha() {
        if (!::player.isInitialized) return
        br.com.saimo.tv.Janelinha.atualizar(this, player.playWhenReady, player.videoSize.width, player.videoSize.height)
    }

    private fun entrarNaJanelinha() {
        if (!::player.isInitialized) return
        if (br.com.saimo.tv.Janelinha.entrar(this, player.playWhenReady, player.videoSize.width, player.videoSize.height)) {
            mostrarControles(false)
        }
    }

    override fun onPictureInPictureModeChanged(naJanelinha: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(naJanelinha, config)
        if (naJanelinha) { mostrarControles(false); aviso.visibility = View.GONE; gaveta.fechar() }
        else if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.CREATED) finish()  // fechou no X
    }

    // ---------- tocar ----------

    private fun tocar(i: Int, f: Int = -1) {
        val alvo = (i + canais.size) % canais.size
        // Canal trancado (trocando para cima/baixo): só com a senha.
        val nome = canais[alvo].name
        if (CanaisDaPessoa.precisaSenha(this, nome)) {
            CanaisDaPessoa.abrir(this, nome) { tocar(alvo, f) }
            return
        }
        indice = alvo
        val canal = canais[indice]
        // Sem fonte pedida, o canal abre na última que a pessoa assistiu.
        val pedida = if (f >= 0) f else br.com.saimo.tv.FonteDoCanal.indice(this, canal)
        fonte = pedida.coerceIn(0, (canal.sources.size - 1).coerceAtLeast(0))
        fonteInicial = fonte
        tocou = false
        retomadas = 0
        aviso.visibility = View.GONE
        carregando.visibility = View.VISIBLE
        handler.removeCallbacks(prazo)
        var origem = canal.sources.getOrNull(fonte)
        if (origem == null) { semSinal(); return }
        // Canal de addon: o vídeo é pedido ao addon agora (o link vence rápido).
        if (br.com.saimo.tv.AddonsCanais.ehCanal(origem.url)) {
            val prontas = br.com.saimo.tv.AddonsCanais.resolvidas(origem.url)
            if (prontas == null) {
                br.com.saimo.tv.AddonsCanais.preparar(origem.url) { if (indice == alvo && !isFinishing) tocar(alvo, f) }
                return
            }
            origem = prontas.firstOrNull() ?: run { semSinal(); return }
        }
        player.setMediaSource(Playback.mediaSource(this, origem))
        player.prepare()
        player.playWhenReady = true
        handler.postDelayed(prazo, PRAZO_MS)
        Preferencias.ultimoCanal = canal.name
        if (::gaveta.isInitialized) gaveta.canalMudou(canal)
        atualizarInfo()
        mostrarControles(true)
    }

    private fun proximaFonte() {
        val canal = canais.getOrNull(indice) ?: return
        val seguinte = (fonte + 1) % canal.sources.size.coerceAtLeast(1)
        if (seguinte != fonteInicial) {
            fonte = seguinte
            tocou = false
            retomadas = 0
            handler.removeCallbacks(prazo)
            player.setMediaSource(Playback.mediaSource(this, canal.sources[fonte]))
            player.prepare()
            handler.postDelayed(prazo, PRAZO_MS)
            atualizarInfo()
        } else {
            semSinal()
        }
    }

    private fun semSinal() {
        handler.removeCallbacks(prazo)
        player.stop()
        carregando.visibility = View.GONE
        avisoTexto.text = getString(R.string.celular_canal_fora)
        aviso.visibility = View.VISIBLE
        mostrarControles(true, fixo = true)
    }

    private val ouvinte = object : Player.Listener {
        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { modoDeCor(tracks) }
        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            if (controles.visibility == View.VISIBLE) atualizarInfo()
            atualizarJanelinha()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            atualizarJanelinha()
            handler.removeCallbacks(contarUso)
            if (isPlaying) { br.com.saimo.tv.Estatisticas.tocando(this@CelularPlayerActivity, true); handler.postDelayed(contarUso, 15_000) }
            else br.com.saimo.tv.Estatisticas.parar()
        }
        override fun onPlaybackStateChanged(estado: Int) {
            when (estado) {
                Player.STATE_READY -> {
                    tocou = true
                    retomadas = 0
                    handler.removeCallbacks(prazo)
                    carregando.visibility = View.GONE
                    canais.getOrNull(indice)?.let {
                        br.com.saimo.tv.FonteDoCanal.guardar(this@CelularPlayerActivity, it, fonte)
                    }
                }
                Player.STATE_BUFFERING -> carregando.visibility = View.VISIBLE
                else -> {}
            }
        }

        override fun onPlayerError(erro: PlaybackException) {
            // Fonte que vinha tocando e tropeçou (rede): reabre a mesma antes de trocar.
            if (tocou && retomadas < 2) {
                retomadas += 1
                player.prepare()
                player.play()
                return
            }
            proximaFonte()
        }
    }

    // ---------- tela ----------

    private fun atualizarInfo() {
        val canal = canais.getOrNull(indice) ?: return
        nome.text = canal.name
        programa.text = if (canal.sources.size > 1) getString(R.string.celular_fonte_de, fonte + 1, canal.sources.size) else ""
        programa.visibility = if (programa.text.isEmpty()) View.GONE else View.VISIBLE
        val tam = player.videoSize
        var resolucao = br.com.saimo.tv.rotuloResolucao(tam.width, tam.height).substringAfter(" · ")
        resolucao += Upscaling.sufixoResolucao(tam.height, tam.width)
        osd.atualizar(canal, numeroDoCanal(canal), resolucao)
        val favorito = Favorites.contains(canal.name)
        estrela.setImageResource(if (favorito) R.drawable.ic_star else R.drawable.ic_star_outline)
        estrela.imageTintList = Ui.tingir(if (favorito) Ui.ACENTO else Ui.TEXTO)
        fontes.visibility = if (canal.sources.size > 1) View.VISIBLE else View.GONE
    }

    private lateinit var osd: OsdDoCanal
    private lateinit var lateralCanais: LinearLayout
    private lateinit var gaveta: GavetaDeCanais
    private lateinit var trava: TravaDaTela

    /** Todos os canais da tela de TV (a gaveta navega por eles, por categoria). */
    private fun canaisDaTela(): List<Channel> =
        CanaisDaPessoa.peneirar(this, br.com.saimo.tv.FontesDesativadas.peneirarCanais(Categorias.ordenar(br.com.saimo.tv.MinhasListas.canaisDaTela())))

    private fun abrirGaveta() {
        val atual = canais.getOrNull(indice)
        val todos = canaisDaTela()
        // A lista que o player percorre veio de uma categoria (ou de todos): a gaveta abre nela.
        val categoria = if (atual == null || canais.size >= todos.size) null
            else if (canais.all { Favorites.contains(it.name) }) Categorias.FAVORITOS
            else Categorias.de(atual)
        gaveta.abrir(atual, categoria)
        // O botão que abriu a lista mostra os controles de novo ao terminar: some com eles depois.
        handler.post { mostrarControles(false) }
    }
    private var numeros: Map<String, Int>? = null

    private fun numeroDoCanal(canal: Channel): Int? {
        val m = numeros ?: Categorias.ordenarFixo(br.com.saimo.tv.FontesDesativadas.peneirarCanais(br.com.saimo.tv.MinhasListas.canaisDaTela()))
            .mapIndexed { i, c -> c.name to i + 1 }.toMap().also { numeros = it }
        return m[canal.name]
    }

    private fun mostrarControles(mostrar: Boolean, fixo: Boolean = false) {
        // Na janelinha não há controles (o toque de um botão que a abriu chamava de novo).
        if (mostrar && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode) return
        if (mostrar) runCatching { atualizarInfo() }
        handler.removeCallbacks(esconder)
        controles.animate().alpha(if (mostrar) 1f else 0f).setDuration(180).withStartAction {
            if (mostrar) controles.visibility = View.VISIBLE
        }.withEndAction {
            if (!mostrar) controles.visibility = View.GONE
        }.start()
        if (mostrar && !fixo) handler.postDelayed(esconder, 4_000)
    }

    // Diálogos (brilho, proporção, fontes) e a volta ao app trazem as barras de volta: some de novo.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) telaCheia()
    }

    private fun telaCheia() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** A programação do canal: o que está no ar e os próximos, com hora e sinopse. */
    private fun mostrarGuiaDoCanal() {
        val canal = canais.getOrNull(indice) ?: return
        val agora = System.currentTimeMillis()
        val hora = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        val dia = java.text.SimpleDateFormat("EEE dd/MM", java.util.Locale.getDefault())
        val lista = Epg.schedule(canal.name).filter { it.stop > agora }.take(40)
        if (lista.isEmpty()) { android.widget.Toast.makeText(this, R.string.celular_sem_programacao, android.widget.Toast.LENGTH_SHORT).show(); return }
        Painel.mostrar(this, getString(R.string.celular_programacao_de, canal.name), lista.map { p ->
            val quando = (if (p.isOnAir(agora)) getString(R.string.celular_no_ar) + " · " else if (p.start - agora > 12 * 3_600_000L) dia.format(java.util.Date(p.start)) + " " else "") +
                hora.format(java.util.Date(p.start)) + " – " + hora.format(java.util.Date(p.stop))
            Painel.Item(p.title, listOfNotNull(quando, p.description?.takeIf { it.isNotBlank() }?.take(110)).joinToString("\n"), marcado = p.isOnAir(agora)) { }
        })
    }

    private fun escolherFonte() {
        val canal = canais.getOrNull(indice) ?: return
        Painel.mostrar(this, getString(R.string.fontes_titulo, canal.name), canal.sources.mapIndexed { i, f ->
            Painel.Item(f.nome ?: getString(R.string.fontes_item_amigavel, i + 1),
                f.quality?.takeUnless { it.equals("Qualidade não informada", true) }, marcado = i == fonte) {
                br.com.saimo.tv.FonteDoCanal.guardar(this, canal, i)
                tocar(indice, i)
            }
        })
    }

    private fun montarTela(): View {
        val raiz = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        video = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            br.com.saimo.tv.Proporcao.aplicar(this)
            setShutterBackgroundColor(0xFF000000.toInt())
        }
        raiz.addView(video, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        carregando = ProgressBar(this).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO) }
        raiz.addView(carregando, FrameLayout.LayoutParams(Ui.dp(this, 48f), Ui.dp(this, 48f), Gravity.CENTER))

        // Gestos: toque mostra/esconde; deslizar na vertical troca de canal.
        val gestos = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                mostrarControles(controles.visibility != View.VISIBLE); return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: e2.x)
                // Deslizar para a direita a partir do terço esquerdo: abre a lista de canais.
                if (abs(vx) > abs(vy) && dx > Ui.dp(this@CelularPlayerActivity, 60f) && (e1?.x ?: 0f) < video.width / 3f) {
                    abrirGaveta(); return true
                }
                val dy = e2.y - (e1?.y ?: e2.y)
                if (abs(vy) > abs(vx) && abs(dy) > Ui.dp(this@CelularPlayerActivity, 60f)) {
                    tocar(if (dy < 0) indice + 1 else indice - 1); return true
                }
                return false
            }
        })
        // O vídeo (e a camada dos controles, nas partes sem botão) consomem o toque antes
        // da raiz: o mesmo detector vai em cada um.
        val aoTocar = View.OnTouchListener { _, e -> gestos.onTouchEvent(e) }
        raiz.setOnTouchListener(aoTocar)
        video.setOnTouchListener(aoTocar)
        this.aoTocar = aoTocar

        controles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0x99000000.toInt())
            setOnTouchListener(aoTocar)
        }
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(context, 20f), Ui.dp(context, 16f), Ui.dp(context, 20f), 0)
        }
        topo.addView(icone(R.drawable.ic_arrow_back, getString(R.string.celular_voltar)) { finish() })
        topo.addView(icone(R.drawable.ic_list, getString(R.string.celular_lista_canais)) { abrirGaveta() })
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 14f), 0, Ui.dp(context, 8f), 0) }
        nome = Ui.texto(this, 20f, negrito = true).apply { isSingleLine = true }
        programa = Ui.texto(this, 14f, Ui.SECUNDARIO).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        textos.addView(nome); textos.addView(programa)
        topo.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        estrela = icone(R.drawable.ic_star_outline, getString(R.string.opcoes_favoritar)) {
            canais.getOrNull(indice)?.let { Favorites.toggle(this, it.name) }
            atualizarInfo()
        }
        topo.addView(estrela)
        topo.addView(icone(R.drawable.ic_guide, getString(R.string.guide)) { mostrarGuiaDoCanal() })
        fontes = icone(R.drawable.ic_swap, getString(R.string.opcoes_fontes)) { escolherFonte() }
        topo.addView(fontes)
        topo.addView(icone(R.drawable.ic_subtitles, getString(R.string.player_audio_legenda)) { Faixas.audioELegenda(this, player) })
        topo.addView(icone(R.drawable.ic_aspect_ratio, getString(R.string.proporcao_titulo)) { br.com.saimo.tv.Proporcao.escolher(this, video) })
        topo.addView(icone(R.drawable.ic_brightness, getString(R.string.brilho_titulo)) { br.com.saimo.tv.Brilho.escolher(this) })
        if (br.com.saimo.tv.Janelinha.disponivel(this)) topo.addView(icone(R.drawable.ic_pip, getString(R.string.player_janelinha)) { entrarNaJanelinha() })
        // Com a TV conectada pelo Saimo Connect: manda este canal para ela.
        // Sem TV conectada o botão também aparece: abre a folha com as TVs da rede.
        topo.addView(icone(R.drawable.ic_live_tv, getString(R.string.celular_connect_ver_na_tv)) {
            canais.getOrNull(indice)?.let { c -> TransmitirParaTv.transmitir(this, TransmitirParaTv.Conteudo.Canal(c.name)) }
        })
        if (br.com.saimo.tv.Transmitir.disponivel) topo.addView(icone(R.drawable.ic_cast, getString(R.string.celular_cast)) {
            val canal = canais.getOrNull(indice) ?: return@icone
            val f = canal.sources.getOrNull(fonte) ?: return@icone
            val exige = !f.referer.isNullOrBlank() || !f.userAgent.isNullOrBlank() || f.headers.isNotEmpty() || f.key != null
            // O canal segue tocando aqui até a TV confirmar (se não der para transmitir, nada muda).
            br.com.saimo.tv.Transmitir.acao?.invoke(this, br.com.saimo.tv.Transmitir.Pedido(f.url, canal.name,
                Epg.nowNext(canal.name)?.first?.title, canal.logo, aoVivo = true, exigeCabecalho = exige,
                alternativas = canal.sources.filter { it.referer.isNullOrBlank() && it.headers.isEmpty() && it.key == null }.map { it.url }))
        })
        controles.addView(topo)

        // Meio vazio (o vídeo); embaixo, canal anterior e seguinte.
        osd = OsdDoCanal(this)
        val rodape = FrameLayout(this).apply { setPadding(Ui.dp(context, 14f), 0, Ui.dp(context, 14f), Ui.dp(context, 16f)) }
        rodape.addView(osd.vista, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        controles.addView(rodape)
        // Canal anterior e seguinte, nas laterais (deslizar também troca).
        val lateral = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END; setPadding(0, 0, Ui.dp(context, 8f), 0) }
        lateral.addView(icone(R.drawable.ic_lock_open, getString(R.string.player_trancar)) { mostrarControles(false); trava.trancar() })
        lateral.addView(icone(R.drawable.ic_arrow_up, getString(R.string.celular_canal_anterior)) { tocar(indice - 1) })
        lateral.addView(icone(R.drawable.ic_arrow_down, getString(R.string.celular_proximo_canal)) { tocar(indice + 1) })
        lateralCanais = lateral
        raiz.addView(controles, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        controles.addView(lateralCanais, 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        aviso = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        avisoTexto = Ui.texto(this, 17f).apply { gravity = Gravity.CENTER }
        aviso.addView(avisoTexto)
        aviso.addView(Ui.texto(this, 15f, Ui.FUNDO, negrito = true).apply {
            text = getString(R.string.celular_tentar_de_novo)
            background = Ui.fundo(Ui.ACENTO, 22f, context)
            setPadding(Ui.dp(context, 24f), Ui.dp(context, 12f), Ui.dp(context, 24f), Ui.dp(context, 12f))
            Ui.tocavel(this)
            setOnClickListener { tocar(indice) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(this@CelularPlayerActivity, 16f) })
        raiz.addView(aviso, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        gaveta = GavetaDeCanais(this, todos = { canaisDaTela() }, numero = { numeroDoCanal(it) }) { lista, i ->
            canais = lista
            CanaisNoAr.lista = lista
            tocar(i)
        }
        raiz.addView(gaveta.vista, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        trava = TravaDaTela(this) { trancada -> if (!trancada) mostrarControles(true) }
        raiz.addView(trava.vista, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Voltar: com a tela trancada só mostra o cadeado; com a lista aberta, fecha a lista.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    trava.trancada -> trava.mostrarDestravar()
                    gaveta.aberta -> gaveta.fechar()
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
                }
            }
        })
        return raiz
    }

    private fun icone(res: Int, descricao: String, aoTocar: () -> Unit) = ImageView(this).apply {
        setImageResource(res)
        imageTintList = Ui.tingir(Ui.TEXTO)
        contentDescription = descricao
        val p = Ui.dp(context, 10f)
        setPadding(p, p, p, p)
        Ui.tocavel(this)
        setOnClickListener {
            aoTocar()
            mostrarControles(true)
        }
        layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 48f), Ui.dp(context, 48f))
    }

    companion object {
        const val EXTRA_INDICE = "indice"
        private const val PRAZO_MS = 15_000L
    }

    /** Canal HDR numa tela HDR: a janela entra em modo HDR (senão a imagem sai apagada). */
    private fun modoDeCor(tracks: androidx.media3.common.Tracks) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val hdr = tracks.groups.any { g ->
            g.type == androidx.media3.common.C.TRACK_TYPE_VIDEO && g.isSelected && (0 until g.length).any { i ->
                g.isTrackSelected(i) && g.getTrackFormat(i).colorInfo?.colorTransfer.let {
                    it == androidx.media3.common.C.COLOR_TRANSFER_ST2084 || it == androidx.media3.common.C.COLOR_TRANSFER_HLG
                }
            }
        }
        @Suppress("DEPRECATION")
        val telaHdr = runCatching { windowManager.defaultDisplay.isHdr }.getOrDefault(false)
        br.com.saimo.tv.CorDoVideo.aplicar(window, hdr, telaHdr)
    }
}
