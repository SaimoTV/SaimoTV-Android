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
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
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
 * ou freia de leve; grande: pula direto. Um ajuste fino compensa o atraso do
 * fone Bluetooth.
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

        /** Tela da TV que toca aqui: "0", "1" ou nulo (desligado). */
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
        fun definirAtrasoFone(c: Context, ms: Int) = c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("atraso", ms.coerceIn(-1000, 1000)).apply()

        // ---------- onde a TV está ----------

        private val idas = ArrayDeque<Long>()
        private data class Tela(var playing: Boolean, var st: Long, var recebidaEm: Long, val janela: ArrayDeque<Pair<Long, Long>> = ArrayDeque())
        private val telas = HashMap<Int, Tela>()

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
                val t = telas.getOrPut(o.optInt("idx")) { Tela(o.optBoolean("playing"), st, agora) }
                val v = st - agora
                // Salto (troca de canal, pulo no filme): recomeça a conta.
                if (t.janela.isNotEmpty() && abs(v - t.janela.last().first) > 400) t.janela.clear()
                t.playing = o.optBoolean("playing"); t.st = st; t.recebidaEm = agora
                t.janela.addLast(v to agora)
                while (t.janela.isNotEmpty() && agora - t.janela.first().second > 15_000) t.janela.removeFirst()
            }
        }

        /** O ponto da TV agora, na régua dela; nulo sem amostra. */
        private fun pontoDaTv(idx: Int): Long? = synchronized(telas) {
            val t = telas[idx] ?: return null
            if (!t.playing) return t.st
            val base = t.janela.maxOfOrNull { it.first } ?: return null
            base + SystemClock.elapsedRealtime() + (idas.minOrNull()?.div(2) ?: 0)
        }
    }

    private var player: ExoPlayer? = null
    private var urlTocando: String? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        criarCanal()
        val notif = notificacao()
        ServiceCompat.startForeground(this, ID_NOTIF, notif,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        if (player == null) {
            player = ExoPlayer.Builder(this)
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 2_500, 5_000).build())
                .build().apply { playWhenReady = true }
        }
        handler.removeCallbacks(acertar)
        handler.post(acertar)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release(); player = null
        super.onDestroy()
    }

    /** A cada meio segundo: a fonte certa e o ponto junto com o da TV. */
    private val acertar = object : Runnable {
        override fun run() {
            val p = player ?: return
            val tela = telaAtual?.toIntOrNull()
            if (tela == null || !ConnectCliente.conectado) { handler.postDelayed(this, 1000); return }
            val s = ConnectCliente.telas().firstOrNull { it.optInt("idx") == tela }
            val src = s?.optJSONObject("source")
            val url = src?.optString("url")?.takeIf { it.isNotBlank() }
            if (url != null && url != urlTocando) abrir(p, url, src)
            sincronizar(p, tela)
            handler.postDelayed(this, 500)
        }
    }

    private fun abrir(p: ExoPlayer, url: String, src: JSONObject) {
        urlTocando = url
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
        p.play()
    }

    private fun sincronizar(p: ExoPlayer, tela: Int) {
        if (p.playbackState != Player.STATE_READY) return
        val tv = pontoDaTv(tela) ?: return
        val aqui = Sincronia.instante(p) ?: return
        val diferenca = aqui - (tv - atrasoFone(this))
        when {
            abs(diferenca) > 1000 -> { p.seekTo(p.currentPosition - diferenca); p.playbackParameters = PlaybackParameters.DEFAULT }
            abs(diferenca) > 50 -> p.playbackParameters = PlaybackParameters(if (diferenca > 0) 0.97f else 1.03f)
            abs(diferenca) < 20 -> if (p.playbackParameters.speed != 1f) p.playbackParameters = PlaybackParameters.DEFAULT
        }
    }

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
