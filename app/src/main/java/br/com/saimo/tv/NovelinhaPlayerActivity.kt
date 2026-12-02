package br.com.saimo.tv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch

/**
 * Player das novelinhas na TV (e no celular, quando o app roda nele).
 *
 * Os episódios entram todos numa lista só do ExoPlayer: no fim de um, o
 * seguinte começa sozinho e já vinha sendo carregado. O vídeo é em pé
 * (720x1280), então fica centralizado com faixas pretas dos lados. Setas
 * cima e baixo (ou canal +/-) trocam de episódio; OK pausa; voltar sai.
 * Onde a pessoa parou fica guardado (episódio e segundo).
 */
@UnstableApi
class NovelinhaPlayerActivity : ComponentActivity(), Carro.PausaAoDirigir {

    override fun pausarAoDirigir() { player?.pause() }

    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(TamanhoDaTela.envolver(base))
    }


    companion object {
        private const val ID = "novelinha.id"
        fun abrir(context: Context, id: String) =
            context.startActivity(Intent(context, NovelinhaPlayerActivity::class.java).putExtra(ID, id))
    }

    private var player: ExoPlayer? = null
    private lateinit var novelinha: Novelinhas.Novelinha
    private lateinit var titulo: TextView
    private lateinit var episodio: TextView
    private lateinit var dica: TextView
    private lateinit var barra: ProgressBar
    private lateinit var topo: View
    /** No celular: toque, deslizar, botões e lista de episódios (na TV segue o controle remoto). */
    private val toque = BuildConfig.FLAVOR == "celular"
    private var barraToque: SeekBar? = null
    private var arrastando = false
    private var iconePausa: ImageView? = null
    /** Os controles de toque (botões, voltar e a barra): somem sozinhos depois de uns segundos e voltam ao tocar. */
    private val controlesDeToque = mutableListOf<View>()
    private val sumirControles = Runnable { controlesDeToque.forEach { it.animate().alpha(0f).setDuration(350).start() } }

    private fun mostrarControles() {
        if (!toque) return
        controlesDeToque.forEach { it.animate().cancel(); it.alpha = 1f }
        relogio.removeCallbacks(sumirControles)
        if (player?.isPlaying == true && !arrastando) relogio.postDelayed(sumirControles, 3500)
    }
    private val relogio = Handler(Looper.getMainLooper())
    private val esconder = Runnable { topo.animate().alpha(0f).setDuration(400).start() }
    private val acompanhar = object : Runnable {
        override fun run() {
            player?.let { p ->
                val d = p.duration
                if (d > 0) {
                    val fr = (p.currentPosition * 1000 / d).toInt()
                    barra.progress = fr
                    if (!arrastando) barraToque?.progress = fr
                }
                Novelinhas.guardar(this@NovelinhaPlayerActivity, novelinha.id, p.currentMediaItemIndex + 1, p.currentPosition)
            }
            relogio.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val id = intent.getStringExtra(ID).orEmpty()
        lifecycleScope.launch(semDerrubar) {
            Novelinhas.carregar(this@NovelinhaPlayerActivity)
            val n = Novelinhas.porId(id)
            if (n == null) { finish(); return@launch }
            novelinha = n
            montarTela()
            tocar()
        }
    }

    private fun montarTela() {
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val video = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(true)
        }
        raiz.addView(video, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val d = resources.displayMetrics.density
        topo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((32 * d).toInt(), (24 * d).toInt(), (32 * d).toInt(), (24 * d).toInt())
            setBackgroundColor(0x99000000.toInt())
        }
        titulo = TextView(this).apply { setTextColor(Color.WHITE); textSize = 22f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
        episodio = TextView(this).apply { setTextColor(0xCCFFFFFF.toInt()); textSize = 15f }
        dica = TextView(this).apply { setTextColor(0x99FFFFFF.toInt()); textSize = 13f; setText(R.string.novelinhas_dica) }
        (topo as LinearLayout).apply { addView(titulo); addView(episodio); addView(dica) }
        raiz.addView(topo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        barra = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(0xFFFF7EB6.toInt())
        }
        raiz.addView(barra, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (4 * d).toInt(), Gravity.BOTTOM))
        if (toque) montarToque(raiz, video, d)
        setContentView(raiz)
        // Celular: o título começa depois do botão de voltar (e abaixo da barra de status).
        if (toque) (topo as LinearLayout).setPadding((64 * d).toInt(), (34 * d).toInt(), (32 * d).toInt(), (14 * d).toInt())
        titulo.text = novelinha.titulo

        val p = ExoPlayer.Builder(this).build()
        player = p
        video.player = p
        p.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { mostrarEpisodio(); mostrarControles() }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) Novelinhas.guardar(this@NovelinhaPlayerActivity, novelinha.id, novelinha.episodios, 0)
            }
        })
    }

    // ---------- toque (celular) ----------

    private fun proximo() { player?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }; mostrarEpisodio() }
    private fun anterior() { player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0) }; mostrarEpisodio() }

    private fun alternarPausa() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        iconePausa?.let { ic ->
            ic.setImageResource(if (p.isPlaying) R.drawable.ic_play else R.drawable.ic_pause)
            ic.animate().cancel(); ic.alpha = 1f; ic.animate().alpha(0f).setStartDelay(500).setDuration(400).start()
        }
        mostrarEpisodio()
        mostrarControles()
    }

    /** Deslizar para cima: próximo episódio; para baixo: o anterior; toque: pausa. Botões e lista de episódios à direita. */
    private fun montarToque(raiz: FrameLayout, video: PlayerView, d: Float) {
        // Tela inteira, sem as barras do sistema: o vídeo é em pé.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val gestos = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                // Controles escondidos: o primeiro toque só os mostra; com eles à vista, o toque pausa.
                val visiveis = controlesDeToque.firstOrNull()?.alpha?.let { it > 0.5f } ?: true
                if (visiveis) alternarPausa() else mostrarControles()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dy = e2.y - (e1?.y ?: e2.y)
                if (kotlin.math.abs(dy) > 90 * d && kotlin.math.abs(vy) > kotlin.math.abs(vx)) { if (dy < 0) proximo() else anterior(); mostrarControles(); return true }
                return false
            }
        })
        video.setOnTouchListener { _, ev -> gestos.onTouchEvent(ev); true }

        fun botao(icone: Int, descricao: Int, acao: () -> Unit) = ImageView(this).apply {
            setImageResource(icone); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            contentDescription = getString(descricao)
            val pad = (11 * d).toInt(); setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x73000000) }
            setOnClickListener { acao() }
        }
        val coluna = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val lado = (46 * d).toInt()
        fun addB(v: View) = coluna.addView(v, LinearLayout.LayoutParams(lado, lado).apply { topMargin = (12 * d).toInt() })
        addB(botao(R.drawable.ic_arrow_up, R.string.novelinhas_anterior) { anterior() })
        addB(botao(R.drawable.ic_list, R.string.novelinhas_lista) { listaDeEpisodios() })
        addB(botao(R.drawable.ic_arrow_down, R.string.novelinhas_proximo) { proximo() })
        raiz.addView(coluna, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = (10 * d).toInt() })
        controlesDeToque += coluna
        // Voltar, no canto (o gesto do sistema fica escondido com a tela cheia).
        val voltar = botao(R.drawable.ic_arrow_back, R.string.player_voltar) { finish() }
        raiz.addView(voltar, FrameLayout.LayoutParams(lado, lado, Gravity.TOP or Gravity.START).apply { leftMargin = (10 * d).toInt(); topMargin = (34 * d).toInt() })
        controlesDeToque += voltar
        // O ícone de pausa/tocar no meio, que aparece e some a cada toque.
        iconePausa = ImageView(this).apply {
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE); alpha = 0f
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x66000000) }
            val pad = (18 * d).toInt(); setPadding(pad, pad, pad, pad)
        }
        raiz.addView(iconePausa, FrameLayout.LayoutParams((84 * d).toInt(), (84 * d).toInt(), Gravity.CENTER))
        // A barra de baixo, que se arrasta para andar no episódio.
        barraToque = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(0xFFFF7EB6.toInt())
            thumbTintList = android.content.res.ColorStateList.valueOf(0xFFFF7EB6.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x44FFFFFF)
            setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, usuario: Boolean) {}
                override fun onStartTrackingTouch(sb: SeekBar) { arrastando = true; relogio.removeCallbacks(sumirControles) }
                override fun onStopTrackingTouch(sb: SeekBar) {
                    arrastando = false
                    player?.let { p -> val dur = p.duration; if (dur > 0) p.seekTo(dur * sb.progress / 1000) }
                    mostrarControles()
                }
            })
        }
        raiz.addView(barraToque, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (36 * d).toInt(), Gravity.BOTTOM).apply { bottomMargin = (10 * d).toInt() })
        controlesDeToque += barraToque!!
        barra.visibility = View.GONE
    }

    /** Todos os episódios numa grade: tocar num leva a ele (o atual fica marcado). */
    private fun listaDeEpisodios() {
        val p = player ?: return
        val d = resources.displayMetrics.density
        val grade = GridLayout(this).apply { columnCount = 5; setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (8 * d).toInt()) }
        lateinit var dialogo: android.app.AlertDialog
        for (i in 1..novelinha.episodios) {
            grade.addView(TextView(this).apply {
                text = i.toString(); gravity = Gravity.CENTER; textSize = 16f
                val atual = i == p.currentMediaItemIndex + 1
                setTextColor(if (atual) Color.BLACK else Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12 * d; setColor(if (atual) 0xFFFF7EB6.toInt() else 0x33FFFFFF) }
                setOnClickListener { p.seekTo(i - 1, 0); p.play(); dialogo.dismiss(); mostrarEpisodio() }
            }, GridLayout.LayoutParams().apply {
                width = (54 * d).toInt(); height = (48 * d).toInt(); setMargins((4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt())
            })
        }
        dialogo = android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(getString(R.string.novelinhas_lista) + " · " + novelinha.titulo)
            .setView(android.widget.ScrollView(this).apply { addView(grade) })
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun tocar() {
        val p = player ?: return
        val itens = (1..novelinha.episodios).map { MediaItem.fromUri(Novelinhas.url(novelinha, it)) }
        val parada = Novelinhas.parada(this, novelinha.id)
        val inicio = ((parada?.first ?: 1) - 1).coerceIn(0, novelinha.episodios - 1)
        p.setMediaItems(itens, inicio, parada?.second ?: 0L)
        p.prepare()
        p.play()
        mostrarEpisodio()
        relogio.post(acompanhar)
        mostrarControles()
    }

    private fun mostrarEpisodio() {
        val p = player ?: return
        val audio = getString(if (novelinha.dublada) R.string.novelinhas_dublado else R.string.novelinhas_legendado)
        episodio.text = getString(R.string.novelinhas_episodio, p.currentMediaItemIndex + 1, novelinha.episodios, audio)
        topo.animate().cancel()
        topo.alpha = 1f
        relogio.removeCallbacks(esconder)
        relogio.postDelayed(esconder, 4000)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val p = player ?: return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_PAGE_DOWN -> proximo()
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_PAGE_UP -> anterior()
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                if (p.isPlaying) p.pause() else p.play()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> p.seekTo(p.currentPosition + 10_000)
            KeyEvent.KEYCODE_DPAD_LEFT -> p.seekTo((p.currentPosition - 10_000).coerceAtLeast(0))
            else -> return super.onKeyDown(keyCode, event)
        }
        mostrarEpisodio()
        return true
    }

    override fun onStop() {
        super.onStop()
        if (::novelinha.isInitialized) player?.let { Novelinhas.guardar(this, novelinha.id, it.currentMediaItemIndex + 1, it.currentPosition) }
        player?.pause()
    }

    override fun onDestroy() {
        relogio.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}
