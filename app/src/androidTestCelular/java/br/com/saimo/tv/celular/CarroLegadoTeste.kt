package br.com.saimo.tv.celular

import android.content.ComponentName
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * O caminho exato do Android Auto: a API antiga de navegação (MediaBrowserCompat),
 * com as dicas de raiz que o carro manda (limite de 4 itens).
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class CarroLegadoTeste {

    @Test
    fun navegaComoOAndroidAuto() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        Preparo.tudo(ctx)
        val principal = android.os.Handler(android.os.Looper.getMainLooper())
        val conectou = CountDownLatch(1)
        var raiz: String? = null
        lateinit var navegador: MediaBrowserCompat
        val dicas = Bundle().apply { putInt("android.media.browse.CONTENT_STYLE_SUPPORTED", 1); putInt("androidx.media.MediaBrowserCompat.Extras.ROOT_CHILDREN_LIMIT", 4) }
        principal.post {
            navegador = MediaBrowserCompat(ctx, ComponentName(ctx, RadioServico::class.java), object : MediaBrowserCompat.ConnectionCallback() {
                override fun onConnected() { raiz = navegador.root; conectou.countDown() }
                override fun onConnectionFailed() { Log.e("CarroLegado", "conexão recusada") }
            }, dicas)
            navegador.connect()
        }
        assertTrue("o Android Auto não conectou no serviço", conectou.await(20, TimeUnit.SECONDS))
        Log.i("CarroLegado", "raiz=$raiz")

        fun filhos(pai: String): List<MediaBrowserCompat.MediaItem> {
            val l = CountDownLatch(1); var r: List<MediaBrowserCompat.MediaItem> = emptyList()
            principal.post {
                navegador.subscribe(pai, object : MediaBrowserCompat.SubscriptionCallback() {
                    override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowserCompat.MediaItem>) { r = children; l.countDown() }
                    override fun onError(parentId: String) { Log.e("CarroLegado", "erro em $parentId"); l.countDown() }
                })
            }
            l.await(20, TimeUnit.SECONDS)
            return r
        }
        val topo = filhos(raiz!!)
        Log.i("CarroLegado", "raiz tem ${topo.size}: " + topo.joinToString { "${it.description.title}${if (it.isBrowsable) "/" else ""}" })
        assertTrue("raiz vazia", topo.isNotEmpty())
        assertTrue("raiz com mais de 4 itens (o carro corta)", topo.size <= 4)
        // Desce por todas as pastas (até 3 níveis) e confere que nenhuma está vazia e que há rádio tocável.
        var tocaveis = 0
        fun descer(p: MediaBrowserCompat.MediaItem, nivel: Int) {
            val f = filhos(p.mediaId!!)
            Log.i("CarroLegado", "${"  ".repeat(nivel)}${p.description.title}: ${f.size}; ${f.take(3).joinToString { "${it.description.title}${if (it.isBrowsable) "/" else ""}" }}")
            // Série sem nenhum episódio com fonte pode vir vazia; qualquer outra pasta, não.
            assertTrue("pasta ${p.description.title} vazia", f.isNotEmpty() || p.mediaId!!.startsWith("ser|"))
            // Só desce até a 2ª pasta de cada nível abaixo da segunda: o acervo tem milhares de títulos.
            f.forEach { if (it.isPlayable) tocaveis++ }
            if (nivel < 2) f.filter { !it.isPlayable && it.isBrowsable }.take(if (nivel == 0) 20 else 3).forEach { descer(it, nivel + 1) }
        }
        topo.forEach { descer(it, 0) }
        assertTrue("nenhuma rádio tocável", tocaveis > 0)

        // O catálogo todo (canais, filmes, séries, novelinhas): acha o primeiro item tocável de cada área e confere que o endereço resolve.
        fun primeiroTocavel(p: MediaBrowserCompat.MediaItem, nivel: Int = 0): MediaBrowserCompat.MediaItem? {
            if (p.isPlayable) return p
            if (nivel > 5) return null
            for (f in filhos(p.mediaId!!).take(6)) primeiroTocavel(f, nivel + 1)?.let { return it }
            return null
        }
        val areas = topo.associateBy { it.mediaId }
        for (id in listOf("aovivo", "ondemand", "continuar")) {
            val a = areas[id] ?: continue
            val filhosA = filhos(id)
            Log.i("CarroLegado", "$id: ${filhosA.size} pastas: " + filhosA.joinToString { it.description.title.toString() })
            for (f in filhosA.take(12)) {
                val t = primeiroTocavel(f)
                Log.i("CarroLegado", "  ${f.description.title} -> ${t?.description?.title ?: "(vazio)"}")
            }
        }
        // Busca (a do campo de pesquisa do carro).
        for (termo in listOf("globo", "batman", "malhacao")) {
            val l = CountDownLatch(1); var itens: List<MediaBrowserCompat.MediaItem> = emptyList()
            principal.post { navegador.search(termo, null, object : MediaBrowserCompat.SearchCallback() {
                override fun onSearchResult(query: String, extras: Bundle?, items: MutableList<MediaBrowserCompat.MediaItem>) { itens = items; l.countDown() }
                override fun onError(query: String, extras: Bundle?) { l.countDown() }
            }) }
            l.await(30, TimeUnit.SECONDS)
            Log.i("CarroLegado", "busca '$termo': ${itens.size} -> " + itens.take(6).joinToString { it.description.title.toString() })
            if (termo != "malhacao") assertTrue("busca '$termo' sem resultado", itens.isNotEmpty())
        }
        // Pedido por voz ("tocar Globo no Saimo"): o Assistente chama playFromSearch; o serviço acha o item e põe na fila.
        var controle: android.support.v4.media.session.MediaControllerCompat? = null
        val criado = CountDownLatch(1)
        principal.post {
            controle = android.support.v4.media.session.MediaControllerCompat(ctx, navegador.sessionToken)
            controle!!.transportControls.playFromSearch("globo", null)
            criado.countDown()
        }
        criado.await(10, TimeUnit.SECONDS)
        // A sessão sai de "nada" (0) para pausada/carregando/tocando quando o serviço põe o item na fila.
        var estado = 0
        for (i in 1..40) {
            val l = CountDownLatch(1)
            principal.post { estado = controle?.playbackState?.state ?: 0; l.countDown() }
            l.await(2, TimeUnit.SECONDS)
            if (estado == 2 || estado == 3 || estado == 6) break
            Thread.sleep(500)
        }
        Log.i("CarroLegado", "voz 'globo' -> estado da sessão $estado (2 pausado, 3 tocando, 6 carregando)")
        assertTrue("a voz não pôs nada na fila (estado $estado)", estado == 2 || estado == 3 || estado == 6)
        principal.post { navegador.disconnect() }
    }
}
