package br.com.saimo.tv.celular

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import br.com.saimo.tv.R
import br.com.saimo.tv.Radios
import coil3.load
import coil3.request.crossfade
import com.google.common.util.concurrent.MoreExecutors

/**
 * A rádio no ar, no celular: a logo grande, o nome e o estilo, anterior,
 * tocar/pausar e próxima (na lista de onde ela veio). O som segue em segundo
 * plano pelo [RadioServico].
 */
@UnstableApi
class CelularRadioActivity : TelaCelular() {

    companion object {
        private const val EXTRA_NOME = "nome"
        private const val EXTRA_URL = "url"
        fun abrir(c: Context, nome: String, url: String) = c.startActivity(Intent(c, CelularRadioActivity::class.java)
            .putExtra(EXTRA_NOME, nome).putExtra(EXTRA_URL, url).apply { if (c !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    private var controle: MediaController? = null
    private val ouvinte = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { refazer() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        titulo(getString(R.string.celular_radios))
        conectar(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        controle?.let { tocarDoPedido(it, intent) }
    }

    private fun conectar(pedido: Intent) {
        val token = SessionToken(this, ComponentName(this, RadioServico::class.java))
        val futuro = MediaController.Builder(this, token).buildAsync()
        futuro.addListener({
            val c = runCatching { futuro.get() }.getOrNull() ?: return@addListener
            if (isFinishing || isDestroyed) { c.release(); return@addListener }
            controle = c
            c.addListener(ouvinte)
            tocarDoPedido(c, pedido)
            refazer()
        }, MoreExecutors.directExecutor())
    }

    /** A rádio pedida: a lista de rádios inteira vira a fila, a partir dela. */
    private fun tocarDoPedido(c: MediaController, pedido: Intent) {
        val nome = pedido.getStringExtra(EXTRA_NOME) ?: return
        val url = pedido.getStringExtra(EXTRA_URL) ?: return
        pedido.removeExtra(EXTRA_NOME)
        if (c.currentMediaItem?.mediaId == url && c.isPlaying) return
        val todas = Radios.locais(this).ifEmpty { listOf(Radios.Radio(nome, url, null)) }
        val i = todas.indexOfFirst { it.url == url }.takeIf { it >= 0 } ?: 0
        val lista = if (todas.any { it.url == url }) todas else listOf(Radios.Radio(nome, url, null))
        c.setMediaItems(lista.map(::item), i, 0)
        c.prepare()
        c.play()
        Radios.ouviu(this, nome)
    }

    private fun item(r: Radios.Radio) = MediaItem.Builder().setMediaId(r.url).setUri(r.url)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(r.nome).setStation(r.nome)
            .setArtist(Radios.estiloDe(r)?.let { getString(it.titulo) } ?: getString(R.string.celular_radios))
            .setArtworkUri(r.logo?.let { Uri.parse(it) }).setIsPlayable(true).build())
        .build()

    override fun onDestroy() {
        controle?.removeListener(ouvinte)
        controle?.release()
        super.onDestroy()
    }

    override fun montar() {
        val c = controle
        val item = c?.currentMediaItem
        if (c == null || item == null) { carregando(); return }
        val meta = item.mediaMetadata
        val carregandoSom = c.playbackState == Player.STATE_BUFFERING
        espaco(24)
        corpo.addView(FrameLayout(this).apply {
            background = Ui.fundo(Ui.CARTAO_FORTE, 28f, context, Ui.BORDA); clipToOutline = true
            val inicial = texto(64f, Ui.ACENTO, negrito = true).apply { text = meta.title?.firstOrNull()?.uppercase() ?: "R"; gravity = Gravity.CENTER }
            addView(inicial, FrameLayout.LayoutParams(-1, -1))
            meta.artworkUri?.let { u ->
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER; val p = dp(28); setPadding(p, p, p, p)
                    load(u.toString()) { crossfade(true); listener(onSuccess = { _, _ -> inicial.visibility = View.GONE }) }
                }, FrameLayout.LayoutParams(-1, -1))
            }
        }, LinearLayout.LayoutParams(dp(240), dp(240)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        corpo.addView(texto(13f, Ui.sobre(Ui.AO_VIVO), negrito = true).apply {
            text = getString(R.string.celular_connect_ao_vivo); background = Ui.fundo(Ui.AO_VIVO, 8f, context)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(20) })
        corpo.addView(texto(26f, negrito = true).apply {
            text = meta.title; gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(12), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        corpo.addView(texto(15f, Ui.ACENTO_CLARO).apply { text = meta.artist; gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) }, LinearLayout.LayoutParams(-1, -2))

        corpo.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(0, dp(28), 0, 0)
            fun botao(ic: Int, desc: Int, tamanho: Int, primario: Boolean, acao: () -> Unit) = FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (primario) Ui.ACENTO else Ui.CARTAO_FORTE) }
                contentDescription = getString(desc)
                if (primario && carregandoSom) addView(ProgressBar(context).apply { indeterminateTintList = Ui.tingir(Ui.FUNDO) }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
                else addView(ImageView(context).apply { setImageResource(ic); imageTintList = Ui.tingir(if (primario) Ui.FUNDO else Ui.TEXTO) },
                    FrameLayout.LayoutParams(dp(tamanho / 2), dp(tamanho / 2), Gravity.CENTER))
                Ui.tocavel(this); setOnClickListener { acao() }
                layoutParams = LinearLayout.LayoutParams(dp(tamanho), dp(tamanho)).apply { marginStart = dp(12); marginEnd = dp(12) }
            }
            addView(botao(R.drawable.ic_skip_next, R.string.celular_radio_anterior, 60, false) { c.seekToPreviousMediaItem() }.apply { rotation = 180f })
            addView(botao(if (c.isPlaying || c.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play, R.string.celular_radio_tocar, 84, true) {
                if (c.playWhenReady) c.pause() else { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() }
            })
            addView(botao(R.drawable.ic_skip_next, R.string.celular_radio_proxima, 60, false) { c.seekToNextMediaItem() })
        }, LinearLayout.LayoutParams(-1, -2))

        c.playerError?.let { aviso(getString(R.string.celular_radio_erro)) }
        paragrafo(getString(R.string.celular_radio_dica))
        link(getString(R.string.celular_radio_parar), Ui.SECUNDARIO) { c.stop(); c.clearMediaItems(); finish() }
    }
}
