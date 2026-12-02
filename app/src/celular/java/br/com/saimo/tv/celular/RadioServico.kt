package br.com.saimo.tv.celular

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import br.com.saimo.tv.Playback
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * O som do Saimo fora da tela e no carro: rádios, canais ao vivo, filmes,
 * séries, novelinhas e o que estava em andamento tocam com a tela apagada, com
 * os controles na notificação, na tela de bloqueio, no fone Bluetooth e no
 * Android Auto (serviço de biblioteca de mídia; o carro não mostra vídeo com o
 * carro andando, então aqui é só o som). O catálogo está em [CatalogoCarro];
 * a tela [CelularRadioActivity] conversa com o serviço por um MediaController.
 */
@UnstableApi
class RadioServico : MediaLibraryService() {

    private var sessao: MediaLibrarySession? = null
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var catalogo: CatalogoCarro

    /** Qual das fontes de cada item está valendo (a seguinte entra quando a atual falha). */
    private val tentativa = ConcurrentHashMap<String, Int>()

    /**
     * Canais, filmes e episódios tocam pela mesma montagem do player do app
     * ([Playback.mediaSource]: cabeçalhos, DRM, HLS); rádio e o resto, pela comum.
     */
    private inner class Fabrica : MediaSource.Factory {
        private val padrao = DefaultMediaSourceFactory(androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(Playback.client)
            .setUserAgent(Playback.DEFAULT_USER_AGENT))

        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory { padrao.setDrmSessionManagerProvider(provider); return this }
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory { padrao.setLoadErrorHandlingPolicy(policy); return this }
        override fun getSupportedTypes(): IntArray = padrao.supportedTypes

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            val lista = catalogo.fontes[mediaItem.mediaId]
            if (lista.isNullOrEmpty()) return padrao.createMediaSource(mediaItem)
            val i = (tentativa[mediaItem.mediaId] ?: 0).coerceIn(0, lista.lastIndex)
            return ComOsDados(Playback.mediaSource(this@RadioServico, lista[i]), mediaItem)
        }
    }

    /**
     * A fonte montada pelo [Playback] carrega um MediaItem só com o endereço: sem
     * isto o carro mostrava "Sem título" e o ícone genérico. Aqui o item com
     * nome, programa e logo passa a ser o da fonte e o da linha do tempo.
     */
    private class ComOsDados(fonte: MediaSource, private val item: MediaItem) : WrappingMediaSource(fonte) {
        override fun getMediaItem(): MediaItem = item
        override fun onChildSourceInfoRefreshed(newTimeline: Timeline) {
            refreshSourceInfo(object : ForwardingTimeline(newTimeline) {
                override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
                    super.getWindow(windowIndex, window, defaultPositionProjectionUs)
                    window.mediaItem = item
                    return window
                }
            })
        }
    }

    override fun onCreate() {
        super.onCreate()
        catalogo = CatalogoCarro(this)
        // O guia que já está no aparelho (sem baixar): o carro mostra o programa no ar.
        escopo.launch { runCatching { br.com.saimo.tv.Epg.carregarCache(this@RadioServico) } }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(Fabrica())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLivePlaybackSpeedControl(DefaultLivePlaybackSpeedControl.Builder().setFallbackMinPlaybackSpeed(1f).setFallbackMaxPlaybackSpeed(1f).build())
            .build()
        // Só o som: sem decodificar imagem, o carro e a bateria agradecem.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // A fonte não abriu: tenta a seguinte do mesmo canal.
                val item = player.currentMediaItem ?: return
                val total = catalogo.fontes[item.mediaId]?.size ?: 0
                val atual = tentativa[item.mediaId] ?: 0
                if (atual + 1 < total) {
                    tentativa[item.mediaId] = atual + 1
                    player.setMediaItem(item, C.TIME_UNSET); player.prepare(); player.play()
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.let { tentativa[it.mediaId] = 0 }
                // Fila de canais ou rádios dá a volta (o avançar do volante no último
                // volta ao primeiro); filme e episódio não se repetem sozinhos.
                val id = mediaItem?.mediaId.orEmpty()
                val modo = if (id.startsWith("canal:") || id.startsWith("radio:")) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                if (player.repeatMode != modo) player.repeatMode = modo
            }
        })
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, CelularRadioActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        sessao = MediaLibrarySession.Builder(this, player, Biblioteca()).setSessionActivity(abrir).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = sessao

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = sessao?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        escopo.cancel()
        sessao?.run { player.release(); release() }
        sessao = null
        super.onDestroy()
    }

    private fun <T> assincrono(bloco: suspend () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        escopo.launch { runCatching { bloco() }.onSuccess { f.set(it) }.onFailure { f.setException(it) } }
        return f
    }

    private inner class Biblioteca : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> {
            val raiz = MediaItem.Builder().setMediaId(CatalogoCarro.RAIZ).setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder().setTitle(getString(br.com.saimo.tv.R.string.app_name)).setIsBrowsable(true).setIsPlayable(false)
                    .setMediaType(androidx.media3.common.MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()
            // Pastas em lista; os itens, em lista também (capa pequena, nome inteiro).
            val extras = Bundle().apply {
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            }
            return Futures.immediateFuture(LibraryResult.ofItem(raiz, LibraryParams.Builder().setExtras(extras).build()))
        }

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
                                   page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            assincrono {
                val todos = runCatching { catalogo.filhos(parentId) }.getOrDefault(emptyList())
                val pedaco = if (pageSize in 1 until Int.MAX_VALUE) todos.drop(page * pageSize).take(pageSize) else todos
                LibraryResult.ofItemList(ImmutableList.copyOf(pedaco), params)
            }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> =
            assincrono {
                val item = catalogo.resolver(MediaItem.Builder().setMediaId(mediaId).build())
                if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError<MediaItem>(SessionError.ERROR_BAD_VALUE)
            }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> =
            assincrono {
                val n = runCatching { catalogo.buscar(query).size }.getOrDefault(0)
                session.notifySearchResultChanged(browser, query, n, params)
                LibraryResult.ofVoid()
            }

        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String,
                                       page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            assincrono {
                val todos = runCatching { catalogo.buscar(query) }.getOrDefault(emptyList())
                val pedaco = if (pageSize in 1 until Int.MAX_VALUE) todos.drop(page * pageSize).take(pageSize) else todos
                LibraryResult.ofItemList(ImmutableList.copyOf(pedaco), params)
            }

        /** O que o carro (ou "tocar X no Saimo") pediu, já com endereço; pedido por voz vira o melhor item achado. */
        override fun onSetMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
                                     startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            assincrono {
                // Um canal ou rádio escolhido na lista do carro: a fila é a pasta
                // dele, para o avançar/voltar do volante trocar de canal.
                if (mediaItems.size == 1) {
                    catalogo.fila(mediaItems[0].mediaId)?.let { (fila, i) ->
                        return@assincrono MediaSession.MediaItemsWithStartPosition(fila, i, C.TIME_UNSET)
                    }
                }
                val prontos = mutableListOf<MediaItem>()
                for (item in mediaItems) catalogo.pronto(item)?.let { prontos += it }
                if (prontos.isEmpty()) throw UnsupportedOperationException("nada para tocar")
                val inicio = if (startPositionMs != C.TIME_UNSET) startPositionMs else catalogo.inicios[prontos.first().mediaId] ?: C.TIME_UNSET
                MediaSession.MediaItemsWithStartPosition(prontos, if (startIndex in prontos.indices) startIndex else 0, inicio)
            }

        override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            assincrono { mediaItems.mapNotNull { catalogo.pronto(it) }.toMutableList() }
    }
}
