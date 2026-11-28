package br.com.saimo.tv.celular

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import br.com.saimo.tv.Playback
import br.com.saimo.tv.R
import br.com.saimo.tv.Sincronia
import br.com.saimo.tv.Source
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * O som da TV no fone do celular, junto com a imagem dela.
 *
 * O celular toca o mesmo canal (o HLS passa pelo `/hls` da TV, que escreve a
 * marca de horário de cada trecho na régua dela) e mede o próprio ponto com o
 * [Sincronia.instante] do TV Box. A TV avisa o ponto dela a cada segundo
 * (`pos`); o atraso do Wi-Fi é estimado pelo ping. Diferença pequena: acelera
 * ou freia de leve (até 8%, pela mediana das últimas medidas); grande: pula
 * direto, já mirando à frente do tempo que o player leva para voltar a tocar.
 * Só o som é decodificado. O atraso do fone (ajuste fino e saltos) entra na
 * conta. Tudo como no app antigo (ConnectAudioHost.tsx e sincroniaTv.ts).
 *
 * Roda num serviço com notificação: continua com a tela apagada.
 */
@UnstableApi
class SomDaTv : Service() {

    companion object {
        private const val CANAL = "som_da_tv"
        private const val ID_NOTIF = 4421
        private const val EXTRA_TELA = "tela"
        private const val PREFS = "som_da_tv"

        /** Quanto o som daqui está à frente (+) ou atrás (−) da TV, na última medida (ms). */
        @Volatile var ultimaDiferenca: Long? = null

        /** Canal sem régua (a TV não diz onde está): só o ajuste manual vale. */
        @Volatile var semRegua = false; private set

        /** Quanto a TV está atrás da ponta ao vivo (o buffer dela), em ms. */
        fun bufferDaTv(): Long? = ConnectCliente.telaAtual()?.optLong("liveOffset")?.takeIf { it > 0 }

        /** Tela da TV que toca aqui: "0", "1", "both" (as duas) ou nulo (desligado). */
        @Volatile var telaAtual: String? = null; private set

        fun ligar(c: Context, tela: String) {
            telaAtual = tela
            ConnectCliente.somNoCelular(tela)
            val i = Intent(c, SomDaTv::class.java).putExtra(EXTRA_TELA, tela)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }

        fun parar(c: Context) {
            if (telaAtual != null) ConnectCliente.somNoCelular("none")
            telaAtual = null
            c.stopService(Intent(c, SomDaTv::class.java))
        }

        /** Reconectou: avisa a TV de novo que o som está aqui. */
        fun aoReconectar(c: Context) { telaAtual?.let { ConnectCliente.somNoCelular(it) } }

        /** Ajuste do fone Bluetooth, em ms (positivo atrasa o som daqui). */
        fun atrasoFone(c: Context): Int = c.getSharedPreferences(PREFS, MODE_PRIVATE).getInt("atraso", 0)
        fun definirAtrasoFone(c: Context, ms: Int) = c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("atraso", ms.coerceIn(-10_000, 30_000)).apply()

        /** Abaixo disso, som e imagem estão juntos. */
        private const val OK_MS = 20L
        /** Acima disso a correção volta a agir (folga para não oscilar). */
        private const val RETOMA_MS = 50L
        /** Acima disso pula direto em vez de acelerar ou frear. */
        private const val PULO_MS = 1000L

        // ---------- onde a TV está (porte do sincroniaTv.ts do app antigo) ----------

        private val idas = ArrayDeque<Long>()
        private data class Tela(var playing: Boolean, var st: Long, var recebidaEm: Long, val janela: ArrayDeque<Pair<Long, Long>> = ArrayDeque())
        private val telas = HashMap<Int, Tela>()
        private const val JANELA_MS = 15_000L
        /** Um aviso que difere disto da base é a TV pulando ou travando. */
        private const val SALTO_MS = 400L

        fun registrarPong(rtt: Long) = synchronized(telas) {
            if (rtt !in 0..4999) return
            idas.addLast(rtt); if (idas.size > 16) idas.removeFirst()
        }

        fun registrarPosicoes(arr: JSONArray) = synchronized(telas) {
            val agora = SystemClock.elapsedRealtime()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.has("st")) continue
                val st = o.optLong("st")
                val playing = o.optBoolean("playing")
                val v = st - agora
                val t = telas.getOrPut(o.optInt("idx")) { Tela(playing, st, agora) }
                val base = t.janela.maxOfOrNull { it.first }
                // Recomeça a conta quando a TV volta a tocar ou salta (troca de fonte, travou).
                if (!playing || !t.playing || (base != null && abs(v - base) > SALTO_MS)) t.janela.clear()
                t.playing = playing; t.st = st; t.recebidaEm = agora
                if (playing) {
                    t.janela.addLast(v to agora)
                    while (t.janela.isNotEmpty() && agora - t.janela.first().second >= JANELA_MS) t.janela.removeFirst()
                }
            }
        }

        /** "Sincronizar com o buffer da TV": esquece as medidas e mede de novo. */
        fun ressincronizar() = synchronized(telas) { telas.values.forEach { it.janela.clear() }; ultimaDiferenca = null }

        /**
         * O instante que a TV mostra agora (ms na régua dela), ou nulo sem como
         * saber (sem ping, aviso velho, canal sem régua).
         */
        private fun pontoDaTv(idx: Int): Long? = synchronized(telas) {
            val t = telas[idx] ?: return null
            val meia = idas.minOrNull()?.div(2) ?: return null
            val agora = SystemClock.elapsedRealtime()
            if (agora - t.recebidaEm > 5000) return null
            if (!t.playing || t.janela.isEmpty()) return if (t.playing) null else t.st
            t.janela.maxOf { it.first } + agora + meia
        }

        /** Se a tela da TV está tocando (nulo sem saber). */
        private fun tvTocando(idx: Int): Boolean? = synchronized(telas) {
            val t = telas[idx] ?: return null
            if (SystemClock.elapsedRealtime() - t.recebidaEm > 5000) null else t.playing
        }
    }

    /** Um player por tela da TV que toca aqui ("Ambos" na multi tela: dois). */
    private val players = HashMap<Int, ExoPlayer>()
    private val urls = HashMap<Int, String>()
    private val controles = HashMap<Int, Controle>()
    private val handler = Handler(Looper.getMainLooper())

    /** O controle de sincronia de cada player (o do ConnectAudioHost.tsx). */
    private class Controle {
        var ultimoPulo = 0L
        val pulos = ArrayDeque<Long>()
        var pausaDePulos = 0L
        val amostras = ArrayDeque<Long>()
        var puloPendente = false
        /** Quanto o player leva para voltar a tocar depois de um pulo. */
        var antecipacao = 300L
        var corrigindo = false
        var temRegua = false
        var atrasoAplicado = 0
        var semReguaDesde = 0L
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        criarCanal()
        ServiceCompat.startForeground(this, ID_NOTIF, notificacao(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        handler.removeCallbacks(acertar)
        handler.post(acertar)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        players.values.forEach { it.release() }; players.clear(); urls.clear(); controles.clear()
        ultimaDiferenca = null; semRegua = false
        super.onDestroy()
    }

    private fun player(idx: Int) = players.getOrPut(idx) {
        ExoPlayer.Builder(this)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 2_500, 5_000).build())
            // A velocidade é só do controle de sincronia daqui: o ajuste ao vivo do ExoPlayer brigaria com ele.
            .setLivePlaybackSpeedControl(DefaultLivePlaybackSpeedControl.Builder()
                .setFallbackMinPlaybackSpeed(1f).setFallbackMaxPlaybackSpeed(1f).build())
            .build().apply {
                playWhenReady = true
                // Só o som: sem decodificar a imagem, o pulo é quase instantâneo e gasta bem menos bateria.
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        // Erro: tenta de novo daqui a pouco, do zero.
                        handler.postDelayed({ urls.remove(idx) }, 2500)
                    }
                })
            }
    }

    /** A cada 250 ms: a fonte certa e o ponto junto com o da TV. */
    private val acertar = object : Runnable {
        override fun run() {
            val escolhidas = when (telaAtual) { "both" -> listOf(0, 1); null -> emptyList(); else -> listOfNotNull(telaAtual?.toIntOrNull()) }
            if (!ConnectCliente.conectado) { handler.postDelayed(this, 1000); return }
            val estado = ConnectCliente.estado
            val vod = estado?.optString("mode") == "vod"
            // Tela que saiu (multi tela desligada): o player dela para.
            (players.keys - escolhidas.toSet()).forEach { players.remove(it)?.release(); urls.remove(it); controles.remove(it) }
            for (idx in escolhidas) {
                val s = ConnectCliente.telas().firstOrNull { it.optInt("idx") == idx } ?: continue
                val src = s.optJSONObject("source") ?: continue
                val url = src.optString("url").takeIf { it.isNotBlank() } ?: continue
                val p = player(idx)
                p.volume = 1f
                if (url != urls[idx]) {
                    controles[idx] = Controle()
                    abrir(p, idx, url, src, if (vod && idx == 0) estado?.optJSONObject("vod")?.optLong("pos")?.takeIf { it > 0 } else null)
                }
                sincronizar(p, idx, vod)
            }
            handler.postDelayed(this, 250)
        }
    }

    private fun abrir(p: ExoPlayer, idx: Int, url: String, src: JSONObject, inicio: Long?) {
        urls[idx] = url
        fun txt(k: String) = src.optString(k).takeIf { it.isNotBlank() && it != "null" }
        val drm = txt("keyId") != null && txt("key") != null
        val hls = url.substringBefore('?').lowercase().let { it.endsWith(".m3u8") || it.endsWith(".txt") }
        val tv = ConnectCliente.tv
        val endereco = if (hls && !drm && tv != null) {
            // Pelo /hls da TV: a lista vem com a marca de horário na régua dela.
            Uri.parse("http://${tv.ip}:${ConnectCliente.PORTA}/hls").buildUpon().appendQueryParameter("u", url).apply {
                txt("referer")?.let { appendQueryParameter("r", it) }
                txt("userAgent")?.let { appendQueryParameter("ua", it) }
            }.build().toString()
        } else url
        p.setMediaSource(Playback.mediaSource(this, Source(endereco, referer = if (endereco == url) txt("referer") else null,
            userAgent = if (endereco == url) txt("userAgent") else null, keyId = txt("keyId"), key = txt("key"))))
        p.prepare()
        if (inicio != null) p.seekTo(inicio)
        p.play()
    }

    private fun sincronizar(p: ExoPlayer, tela: Int, vod: Boolean) {
        val c = controles.getOrPut(tela) { Controle() }
        val atraso = atrasoFone(this)
        tvTocando(tela)?.let { tocando -> if (p.playWhenReady != tocando) p.playWhenReady = tocando }
        if (p.playbackState != Player.STATE_READY) return

        val naTv = pontoDaTv(tela)
        val aqui = if (vod) p.currentPosition else Sincronia.instante(p)?.takeIf { it > 1_000_000_000_000L }
        c.temRegua = naTv != null && aqui != null
        // Sem régua (canal TS direto): o ajuste manual vira um pulo do mesmo tanto.
        val mudou = atraso - c.atrasoAplicado
        c.atrasoAplicado = atraso
        if (naTv == null || aqui == null) {
            if (c.semReguaDesde == 0L) c.semReguaDesde = SystemClock.elapsedRealtime()
            semRegua = SystemClock.elapsedRealtime() - c.semReguaDesde > 5000
            c.amostras.clear(); velocidade(p, 1f); ultimaDiferenca = null
            if (mudou != 0) p.seekTo((p.currentPosition - mudou).coerceAtLeast(0))
            return
        }
        c.semReguaDesde = 0L; semRegua = false
        val agora = SystemClock.elapsedRealtime()
        // Logo depois de um pulo o player ainda está se acomodando.
        if (agora - c.ultimoPulo < 1500) return

        // Positivo: o celular está adiantado. Decide pela mediana das últimas amostras.
        val bruto = aqui - (naTv - atraso)
        c.amostras.addLast(bruto); while (c.amostras.size > 5) c.amostras.removeFirst()
        if (c.amostras.size < 3) return
        val diff = c.amostras.sorted()[c.amostras.size / 2]
        ultimaDiferenca = diff

        // O que sobrou do último pulo ensina quanto o player demora para voltar a tocar.
        if (c.puloPendente) { c.puloPendente = false; c.antecipacao = (c.antecipacao - diff).coerceIn(0, 3000) }

        val absDiff = abs(diff)
        when {
            absDiff > PULO_MS -> {
                // Três pulos em 20 s sem encaixar: o trecho da TV não está aqui. Toca normal e tenta depois.
                if (agora < c.pausaDePulos) { velocidade(p, 1f); return }
                while (c.pulos.isNotEmpty() && agora - c.pulos.first() >= 20_000) c.pulos.removeFirst()
                if (c.pulos.size >= 3) { c.pulos.clear(); c.pausaDePulos = agora + 15_000; velocidade(p, 1f); return }
                c.pulos.addLast(agora); c.ultimoPulo = agora; c.puloPendente = true; c.amostras.clear(); c.corrigindo = false
                velocidade(p, 1f)
                p.seekTo((p.currentPosition + c.antecipacao - diff).coerceAtLeast(0))
            }
            absDiff > RETOMA_MS || (c.corrigindo && absDiff > OK_MS) -> {
                c.corrigindo = true
                // Até 8% mais rápido ou mais lento, proporcional à diferença: some em poucos segundos sem dar para ouvir.
                val ajuste = (absDiff / 4000f).coerceIn(0.02f, 0.08f)
                velocidade(p, Math.round((if (diff > 0) 1 - ajuste else 1 + ajuste) * 100) / 100f)
            }
            else -> { c.corrigindo = false; velocidade(p, 1f) }
        }
    }

    private fun velocidade(p: ExoPlayer, v: Float) { if (p.playbackParameters.speed != v) p.playbackParameters = PlaybackParameters(v) }

    private fun criarCanal() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANAL) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL, getString(R.string.celular_som_canal), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notificacao(): Notification {
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, RemotoActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val parar = PendingIntent.getService(this, 1, Intent(this, PararSom::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_cast)
            .setContentTitle(getString(R.string.celular_som_titulo, ConnectCliente.tv?.nome ?: "TV"))
            .setContentText(getString(R.string.celular_som_texto))
            .setContentIntent(abrir)
            .addAction(0, getString(R.string.celular_som_parar), parar)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }
}

/** O "Parar" da notificação. */
@UnstableApi
class PararSom : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        SomDaTv.parar(this)
        stopSelf()
        return START_NOT_STICKY
    }
}
