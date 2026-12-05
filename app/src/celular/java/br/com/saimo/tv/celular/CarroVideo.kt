package br.com.saimo.tv.celular

import android.content.Intent
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.info.Speed
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.Channel
import br.com.saimo.tv.FontesDesativadas
import br.com.saimo.tv.MinhasListas
import br.com.saimo.tv.Playback
import br.com.saimo.tv.R

/**
 * Vídeo no Android Auto, como os apps instalados pelo AAAD: a tela do carro é uma
 * "superfície" do Car App Library (modelo de navegação) e o ExoPlayer desenha nela.
 *
 * Só existe no APK do site (o da loja tira este serviço: a Play não aceita vídeo
 * no carro). Precisa de "Fontes desconhecidas" nas opções de desenvolvedor do
 * Android Auto, ou do app instalado pelo AAAD.
 *
 * Segurança: com o carro andando (velocidade > 5 km/h) o vídeo pausa e some;
 * volta ao parar. Sem como ler a velocidade, toca só depois de o motorista
 * confirmar que está estacionado.
 */
@UnstableApi
class CarroVideoServico : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = CarroVideoSessao()
}

@UnstableApi
private class CarroVideoSessao : Session() {
    override fun onCreateScreen(intent: Intent): Screen = TelaDoVideo(carContext)
}

@UnstableApi
private class TelaDoVideo(ctx: CarContext) : Screen(ctx), SurfaceCallback {

    private var player: ExoPlayer? = null
    private var superficie: Surface? = null
    private var canais: List<Channel> = emptyList()
    private var indice = -1
    private var fonte = 0
    private var andando = false
    private var semVelocidade = true
    private var estacionadoConfirmado = false
    private var aviso: String? = "Escolha um canal"

    private val aoMudarVelocidade = androidx.car.app.hardware.common.OnCarDataAvailableListener<Speed> { v ->
        val kmh = v.displaySpeedMetersPerSecond.value?.let { it * 3.6f }
            ?: v.rawSpeedMetersPerSecond.value?.let { it * 3.6f }
        if (kmh != null) {
            semVelocidade = false
            val agora = kmh > 5f
            if (agora != andando) {
                andando = agora
                if (andando) player?.pause() else player?.play()
                invalidate()
            }
        }
    }

    init {
        ctx.getCarService(AppManager::class.java).setSurfaceCallback(this)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                runCatching {
                    ctx.getCarService(CarHardwareManager::class.java).carInfo
                        .addSpeedListener(ContextCompat.getMainExecutor(ctx), aoMudarVelocidade)
                }
                canais = FontesDesativadas.peneirarCanais(Categorias.ordenar(MinhasListas.canaisDaTela()))
            }
            override fun onDestroy(owner: LifecycleOwner) {
                runCatching {
                    ctx.getCarService(CarHardwareManager::class.java).carInfo.removeSpeedListener(aoMudarVelocidade)
                }
                player?.release(); player = null
            }
        })
    }

    private fun podeMostrar() = !andando && (!semVelocidade || estacionadoConfirmado)

    override fun onGetTemplate(): Template {
        val acoes = ActionStrip.Builder()
            .addAction(Action.Builder().setTitle("Canais").setOnClickListener { abrirLista() }.build())
            .addAction(Action.Builder().setIcon(icone(R.drawable.ic_skip_previous)).setOnClickListener { trocar(-1) }.build())
            .addAction(Action.Builder().setIcon(icone(R.drawable.ic_skip_next)).setOnClickListener { trocar(1) }.build())
        if (semVelocidade && !estacionadoConfirmado) {
            acoes.addAction(Action.Builder().setTitle("Estou estacionado").setOnClickListener {
                estacionadoConfirmado = true; player?.play(); invalidate()
            }.build())
        }
        val msg = when {
            andando -> "Vídeo pausado: o carro está andando"
            semVelocidade && !estacionadoConfirmado -> "Vídeo só com o carro estacionado"
            else -> aviso
        }
        if (msg != null) carContext.getCarService(AppManager::class.java).showToast(msg, androidx.car.app.CarToast.LENGTH_SHORT)
        return NavigationTemplate.Builder().setActionStrip(acoes.build()).build()
    }

    private fun icone(res: Int) = CarIcon.Builder(IconCompat.createWithResource(carContext, res)).build()

    private fun abrirLista() {
        screenManager.push(object : Screen(carContext) {
            override fun onGetTemplate(): Template {
                val lista = ItemList.Builder()
                canais.take(100).forEachIndexed { i, c ->
                    lista.addItem(Row.Builder().setTitle(c.name).addText(Categorias.de(c))
                        .setOnClickListener { screenManager.pop(); tocar(i) }.build())
                }
                if (canais.isEmpty()) lista.setNoItemsMessage("Adicione uma lista no celular")
                return ListTemplate.Builder().setTitle("Canais").setHeaderAction(Action.BACK).setSingleList(lista.build()).build()
            }
        })
    }

    private fun trocar(passo: Int) {
        if (canais.isEmpty()) return
        tocar(((if (indice < 0) 0 else indice + passo) + canais.size) % canais.size)
    }

    private fun tocar(i: Int, f: Int = 0) {
        val canal = canais.getOrNull(i) ?: return
        val src = canal.sources.getOrNull(f) ?: run { aviso = "${canal.name}: sem sinal"; invalidate(); return }
        indice = i; fonte = f
        val p = player ?: ExoPlayer.Builder(carContext).build().also { novo ->
            player = novo
            novo.addListener(object : Player.Listener {
                // Fonte fora do ar: pula para a próxima do mesmo canal, como no app.
                override fun onPlayerError(error: PlaybackException) { tocar(indice, fonte + 1) }
            })
        }
        superficie?.let { p.setVideoSurface(it) }
        p.setMediaSource(Playback.mediaSource(carContext, src))
        p.prepare()
        p.playWhenReady = podeMostrar()
        aviso = canal.name
        invalidate()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        superficie = container.surface
        player?.setVideoSurface(container.surface)
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        player?.clearVideoSurface()
        superficie = null
    }
}
