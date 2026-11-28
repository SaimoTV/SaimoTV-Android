package br.com.saimo.tv.celular

import android.content.ComponentName
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * O que o Android Auto faz com o app: liga no serviço de mídia, pede a raiz,
 * abre as pastas e toca um item. Roda no emulador com as listas já carregadas.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class CarroTeste {

    @Test
    fun navegaETocaComoOCarro() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        Preparo.tudo(ctx)
        val token = SessionToken(ctx, ComponentName(ctx, RadioServico::class.java))
        val principal = android.os.Handler(android.os.Looper.getMainLooper())
        lateinit var browser: MediaBrowser
        val pronto = java.util.concurrent.CountDownLatch(1)
        principal.post {
            val f = MediaBrowser.Builder(ctx, token).buildAsync()
            f.addListener({ browser = f.get(); pronto.countDown() }, { principal.post(it) })
        }
        assertTrue("não conectou ao serviço", pronto.await(20, TimeUnit.SECONDS))

        fun <T> naPrincipal(bloco: () -> com.google.common.util.concurrent.ListenableFuture<T>): T {
            var futuro: com.google.common.util.concurrent.ListenableFuture<T>? = null
            val l = java.util.concurrent.CountDownLatch(1)
            principal.post { futuro = bloco(); l.countDown() }
            l.await(10, TimeUnit.SECONDS)
            return futuro!!.get(30, TimeUnit.SECONDS)
        }

        val raiz = naPrincipal { browser.getLibraryRoot(null) }
        assertEquals(LibraryResult.RESULT_SUCCESS, raiz.resultCode)
        val topo = naPrincipal { browser.getChildren(raiz.value!!.mediaId, 0, 100, null) }.value!!
        Log.i("CarroTeste", "raiz: " + topo.joinToString { "${it.mediaMetadata.title} (${it.mediaId})" })
        assertTrue("raiz vazia", topo.isNotEmpty())
        // Desce pelas pastas até a primeira rádio tocável, olhando cada nível.
        var atual = topo.first()
        var nivel = 0
        while (atual.mediaMetadata.isBrowsable == true && nivel++ < 5) {
            val filhos = naPrincipal { browser.getChildren(atual.mediaId, 0, 500, null) }.value!!
            Log.i("CarroTeste", "${atual.mediaMetadata.title}: ${filhos.size} itens; ex.: " + filhos.take(3).joinToString { it.mediaMetadata.title.toString() })
            assertTrue("pasta ${atual.mediaMetadata.title} vazia", filhos.isNotEmpty())
            atual = filhos.first()
        }
        val primeiro = atual
        val tocando = java.util.concurrent.CountDownLatch(1)
        principal.post {
            browser.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) tocando.countDown() }
            })
            browser.setMediaItem(primeiro); browser.prepare(); browser.play()
        }
        assertTrue("não começou a tocar: ${primeiro.mediaMetadata.title}", tocando.await(30, TimeUnit.SECONDS))
        Log.i("CarroTeste", "tocando: ${primeiro.mediaMetadata.title}")
        // Filme, episódio de série e novelinha: o carro manda só o id; o serviço resolve o endereço e o som começa.
        fun filhos(id: String) = naPrincipal { browser.getChildren(id, 0, 50, null) }.value!!.toList()
        fun tocarEEsperar(item: androidx.media3.common.MediaItem, rotulo: String) {
            val l = java.util.concurrent.CountDownLatch(1)
            principal.post {
                browser.addListener(object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) l.countDown() } })
                browser.setMediaItem(item); browser.prepare(); browser.play()
            }
            assertTrue("$rotulo não tocou: ${item.mediaMetadata.title}", l.await(90, TimeUnit.SECONDS))
            Log.i("CarroTeste", "$rotulo tocando: ${item.mediaMetadata.title}")
            principal.post { browser.stop() }
            Thread.sleep(1500)
        }
        // Um filme (primeira letra com título tocável).
        val filme = filhos("letra:filmes:A").first { it.mediaMetadata.isPlayable == true }
        tocarEEsperar(filme, "filme")
        // Um episódio: primeira série da letra com temporada com episódio.
        var episodio: androidx.media3.common.MediaItem? = null
        for (serie in filhos("letra:series:A").take(25)) {
            val temp = filhos(serie.mediaId).firstOrNull() ?: continue
            episodio = filhos(temp.mediaId).firstOrNull { it.mediaMetadata.isPlayable == true }
            if (episodio != null) break
        }
        tocarEEsperar(episodio!!, "episódio")
        // Uma novelinha (episódio de um minuto).
        val novelinha = filhos("od:novelinhas").firstOrNull()
        if (novelinha != null) tocarEEsperar(filhos(novelinha.mediaId).first { it.mediaMetadata.isPlayable == true }, "novelinha")
        principal.post { browser.stop(); browser.release() }
    }
}
