package br.com.saimo.tv

import android.app.Application
import android.util.Log
import androidx.media3.common.util.UnstableApi
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.bitmapConfig
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * Para as tarefas que correm por fora do vídeo: guia, catálogo, capas e
 * atualização.
 *
 * Sem ele, qualquer tropeço numa delas — um site que mudou o HTML, um TV Box
 * sem um método do Java — ia direto para o tratador da thread e fechava o app.
 * Foi assim na 1.5: o guia novo chamava um método que o Android 5 e 6 não têm,
 * e a TV fechava dez segundos depois de abrir. Perder o guia é bem menos grave
 * que perder o canal.
 */
val semDerrubar = CoroutineExceptionHandler { _, erro ->
    Log.w("SaimoTV", "tarefa em segundo plano falhou", erro)
    Telemetria.erro(erro)
}

/**
 * Application-wide image loading.
 *
 * Without this, Coil builds its own HTTP stack: logos and posters would go
 * through the system resolver while the video goes over DNS-over-HTTPS, so on a
 * filtered network the picture plays and the artwork silently never arrives.
 * Sharing the player's client keeps both on the same path.
 */
@UnstableApi
class SaimoApp : Application(), SingletonImageLoader.Factory {

    companion object {
        /** O contexto do app, para o que não recebe um (ex.: configuração dos canais regionais). */
        @Volatile var instancia: android.content.Context? = null
            private set

        var atividadeAtual: android.app.Activity? = null
            private set

        /** As telas com menu abertas (para valer na hora um ajuste de aparência). */
        private val abertas = java.util.Collections.newSetFromMap(java.util.WeakHashMap<android.app.Activity, Boolean>())

        /** Recria as telas com menu; os players pegam o ajuste na próxima abertura. */
        fun recriarTodas() {
            abertas.toList().filter { it is TelaComMenu || it is PerfisActivity }
                .filter { !it.isFinishing && !it.isDestroyed }.forEach { it.recreate() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instancia = applicationContext
        Rotas.iniciar()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                abertas += activity
                Carro.aoCriar(activity)
            }
            override fun onActivityStarted(activity: android.app.Activity) {}
            override fun onActivityResumed(activity: android.app.Activity) {
                atividadeAtual = activity
                TamanhoDaTela.instalarFoco(activity)
                Camada.instalar(activity)
                Conta.aoVoltar()
                Connect.notificarMudancaDeEstado()
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                Carro.aoPausar(activity)
                if (atividadeAtual === activity) {
                    atividadeAtual = null
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                // Nenhuma tela do app na frente: foi para segundo plano (não troca de tela).
                if (atividadeAtual == null) Conta.aoSair()
            }
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {
                abertas -= activity
                if (atividadeAtual === activity) {
                    atividadeAtual = null
                }
            }
        })
        Perfis.iniciar(this)
        Preferencias.iniciar(this)
        Upscaling.iniciar(this)
        Enderecos.iniciar(this)
        MinhasListas.iniciar(this)
        Conta.iniciar(this)
        AddonsStore.iniciar(this)
        DebridStore.iniciar(this)
        IdResolver.iniciar(this)
        Vr.iniciar(this)
        Aparelho.conhecer(this)
        Telemetria.iniciar(this)
        FontesDesativadas.iniciar(this)
        Lembretes.iniciar(this)
        // O celular é controle da TV, não TV: não abre o servidor do Connect.
        if (BuildConfig.FLAVOR != "celular") Connect.iniciar(this)
        // As raízes de certificado e o cliente de rede ficam prontos numa
        // thread à parte, enquanto a primeira tela desenha: montados na hora
        // do primeiro pedido, eram até 300 ms na thread da tela num TV Box lento.
        Thread({ runCatching { Confianca.fabrica; Playback.client } }, "aquecer-rede").apply {
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    /**
     * O sistema avisa que a memória está acabando antes de matar alguém. Soltar
     * as imagens guardadas aqui é o que tira este app da frente da fila: elas
     * voltam do disco na próxima rolagem, sem ir à rede.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // App fora da tela (ou o sistema apertando): índices de busca, fichas,
        // legendas e capas na memória voltam do disco ou da rede quando
        // alguém precisar. No TV Box de 1 GB o Início parado passava de
        // 60 MB para 130 MB depois de navegar, e era daí que vinha a morte.
        if (level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
            Memoria.liberar()
            if (level != TRIM_MEMORY_UI_HIDDEN) PaginaActivity.esquecerGuardadas()
        }
        // O guia só sai com o app de fato em segundo plano: o Ao vivo na
        // frente o usa a cada troca de canal.
        if (level >= TRIM_MEMORY_BACKGROUND) Epg.liberar()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = {
                    Playback.client.newBuilder()
                        // Capa vem toda do mesmo servidor, e o padrão do OkHttp é
                        // cinco pedidos por servidor: doze capas na tela chegavam
                        // em três levas. O vídeo usa outro cliente e não disputa.
                        .dispatcher(okhttp3.Dispatcher().apply {
                            maxRequests = 48
                            maxRequestsPerHost = 16
                        })
                        .addInterceptor { chain ->
                            // Alguns CDNs de pôster recusam cliente sem User-Agent.
                            chain.proceed(
                                chain.request().newBuilder()
                                    .header("User-Agent", Playback.DEFAULT_USER_AGENT)
                                    .build())
                        }
                        .build()
                }))
            }
            // Um TV Box tem pouca RAM: um teto explícito evita que a rolagem da
            // lista empurre o player para fora da memória.
            // Num Fire TV de 1 GB o teto cai à metade: logo e capa voltam do
            // disco sem rede, e o que sobra de memória fica para o vídeo.
            .memoryCache {
                // Teto em bytes, não em porcentagem: com largeHeap a porcentagem
                // vira 40 MB de capas num aparelho de 1 GB, e o sistema mata o app.
                MemoryCache.Builder()
                    .maxSizeBytes(when {
                        Aparelho.poucaMemoria -> 18 * 1024 * 1024
                        Aparelho.memoriaModesta -> 32 * 1024 * 1024
                        else -> 64 * 1024 * 1024
                    })
                    .build()
            }
            // Em disco, as imagens sobrevivem ao reinício e a grade abre cheia.
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("imagens").toOkioPath())
                    .maxSizeBytes(160L * 1024 * 1024)
                    .build()
            }
            // Metade da memória por capa nos aparelhos de 1 GB: numa capa de
            // pôster a diferença de cor não se vê do sofá.
            .bitmapConfig(if (Aparelho.poucaMemoria) android.graphics.Bitmap.Config.RGB_565
                          else android.graphics.Bitmap.Config.ARGB_8888)
            .crossfade(false)
            .build()
}
