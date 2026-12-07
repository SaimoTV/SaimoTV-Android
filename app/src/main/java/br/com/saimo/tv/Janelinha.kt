package br.com.saimo.tv

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.core.content.ContextCompat

/**
 * Janelinha (picture-in-picture) dos players do celular: filme, série e ao vivo.
 *
 * Entra pelo botão do player ou sozinha ao sair do app com o vídeo tocando
 * (Android 12+ faz a passagem animada). Na janelinha fica um botão de
 * tocar/pausar. O TV Box não usa: só o app de celular chama isto.
 */
object Janelinha {
    private const val ACAO = "br.com.saimo.tv.JANELINHA_PAUSA"

    fun disponivel(a: Activity): Boolean =
        BuildConfig.FLAVOR == "celular" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            a.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** Proporção do vídeo dentro do que o Android aceita (de 1:2,39 a 2,39:1). */
    private fun proporcao(largura: Int, altura: Int): Rational {
        if (largura <= 0 || altura <= 0) return Rational(16, 9)
        val r = largura.toDouble() / altura
        return when {
            r > 2.39 -> Rational(239, 100)
            r < 1 / 2.39 -> Rational(100, 239)
            else -> Rational(largura, altura)
        }
    }

    private fun parametros(a: Activity, tocando: Boolean, largura: Int, altura: Int): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val pi = PendingIntent.getBroadcast(a, 7, Intent(ACAO).setPackage(a.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val icone = Icon.createWithResource(a, if (tocando) R.drawable.ic_pause else R.drawable.ic_play)
        val rotulo = a.getString(if (tocando) R.string.player_pausar else R.string.player_tocar)
        val b = PictureInPictureParams.Builder()
            .setAspectRatio(proporcao(largura, altura))
            .setActions(listOf(RemoteAction(icone, rotulo, rotulo, pi)))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(tocando)
            b.setSeamlessResizeEnabled(false)
        }
        return b.build()
    }

    /** Atualiza o botão da janelinha e a entrada sozinha (chamar quando toca/pausa ou o vídeo muda de tamanho). */
    fun atualizar(a: Activity, tocando: Boolean, largura: Int, altura: Int) {
        if (!disponivel(a)) return
        parametros(a, tocando, largura, altura)?.let { p ->
            runCatching { a.setPictureInPictureParams(p) }.onFailure { android.util.Log.w("Janelinha", "params", it) }
        }
    }

    /** Entra na janelinha agora. Devolve false se o aparelho não deixa. */
    fun entrar(a: Activity, tocando: Boolean, largura: Int, altura: Int): Boolean {
        if (!disponivel(a)) return false
        val p = parametros(a, tocando, largura, altura) ?: return false
        return runCatching { a.enterPictureInPictureMode(p) }
            .onFailure { android.util.Log.w("Janelinha", "entrar", it) }.getOrDefault(false)
    }

    /** Ouve o botão tocar/pausar da janelinha. Devolve o receptor para soltar no onDestroy. */
    fun ouvirPausa(a: Activity, aoTocar: () -> Unit): BroadcastReceiver? {
        if (!disponivel(a)) return null
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { aoTocar() }
        }
        ContextCompat.registerReceiver(a, r, IntentFilter(ACAO), ContextCompat.RECEIVER_NOT_EXPORTED)
        return r
    }

    fun soltar(a: Activity, r: BroadcastReceiver?) {
        if (r != null) runCatching { a.unregisterReceiver(r) }
    }
}
