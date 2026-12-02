package br.com.saimo.tv

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager

/**
 * Carros com Android embutido (Android Automotive OS). O app de celular roda
 * neles como app de vídeo "estacionado": com o carro parado abre como no
 * celular; quando o carro anda, o sistema cobre a tela e o vídeo tem de parar
 * (o som segue pelo Android Auto / rádios, no [br.com.saimo.tv.celular.RadioServico]).
 *
 * - A tela do carro é deitada e não gira: a orientação fixa das telas (retrato
 *   no celular) é solta para o carro decidir.
 * - Ao ser coberto (onPause), quem toca vídeo pausa: ver [PausaAoDirigir].
 */
object Carro {
    @Volatile private var automotivo: Boolean? = null

    fun automotivo(ctx: Context): Boolean =
        automotivo ?: ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE).also { automotivo = it }

    /** Chamado pelo SaimoApp em cada tela criada. */
    fun aoCriar(activity: Activity) {
        if (!automotivo(activity)) return
        if (activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    /** Chamado pelo SaimoApp quando a tela sai da frente (no carro, também quando ele começa a andar). */
    fun aoPausar(activity: Activity) {
        if (!automotivo(activity)) return
        (activity as? PausaAoDirigir)?.pausarAoDirigir()
    }

    /** Telas que tocam vídeo: no carro, pausam assim que o sistema as cobre. */
    interface PausaAoDirigir {
        fun pausarAoDirigir()
    }
}
