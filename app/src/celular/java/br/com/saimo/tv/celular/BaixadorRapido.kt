package br.com.saimo.tv.celular

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import br.com.saimo.tv.Playback
import br.com.saimo.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Baixador do Saimo para filmes e episódios: o arquivo é dividido em blocos de
 * 8 MB e até [MAX_CONEXOES] conexões baixam blocos diferentes ao mesmo tempo
 * (como os gerenciadores de download de PC). O gerenciador do Android usava
 * uma conexão só, com buffer pequeno, e ficava muito abaixo da internet.
 *
 * - Servidor que não aceita faixas (Range): baixa numa conexão só.
 * - Servidor que limita conexões (403/429/503 numa conexão extra, comum em
 *   listas Xtream): aquela conexão devolve o bloco e sai; as outras seguem.
 * - Fechar o app ou a rede cair não perde o que já veio: o andamento fica em
 *   `<arquivo>.saimo` e o download continua de onde parou ([retomar]).
 *
 * Roda num serviço em primeiro plano (notificação com andamento e velocidade).
 */
internal object BaixadorRapido {

    private const val BLOCO = 8L shl 20
    const val MAX_CONEXOES = 6
    private const val CANAL = "downloads"
    private const val NOTIF = 4301

    private class Tarefa(val chave: String, val url: String, val arquivo: File, val titulo: String) {
        @Volatile var total = -1L
        val baixado = AtomicLong(0)
        @Volatile var situacao = DownloadManager.STATUS_PENDING
        @Volatile var job: Job? = null
        val feitos = ConcurrentHashMap.newKeySet<Long>()
    }

    private val tarefas = ConcurrentHashMap<String, Tarefa>()
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val cliente: OkHttpClient by lazy {
        Playback.client.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun meta(arquivo: File) = File(arquivo.path + ".saimo")

    // ---------- o que a tela pergunta ----------

    /** Andamento no formato do gerenciador do Android (mesmas constantes de situação). */
    fun estado(chave: String, arquivo: File): Baixados.Estado? {
        tarefas[chave]?.let { return Baixados.Estado(it.baixado.get(), it.total.coerceAtLeast(0), it.situacao) }
        val m = meta(arquivo)
        if (m.exists()) {
            val j = runCatching { JSONObject(m.readText()) }.getOrNull() ?: return null
            val total = j.optLong("total", -1)
            val feitos = j.optJSONArray("feitos")?.length() ?: 0
            val baixado = if (total > 0) minOf(total, feitos * BLOCO) else 0L
            return Baixados.Estado(baixado, total.coerceAtLeast(0),
                if (j.optBoolean("falhou")) DownloadManager.STATUS_FAILED else DownloadManager.STATUS_PAUSED)
        }
        return if (arquivo.exists() && arquivo.length() > 0) Baixados.Estado(arquivo.length(), arquivo.length(), DownloadManager.STATUS_SUCCESSFUL) else null
    }

    // ---------- começar, retomar, cancelar ----------

    fun iniciar(c: Context, chave: String, url: String, arquivo: File, titulo: String) {
        meta(arquivo).writeText(JSONObject().put("chave", chave).put("url", url).put("titulo", titulo).put("feitos", JSONArray()).toString())
        comecar(c, Tarefa(chave, url, arquivo, titulo))
    }

    /** Downloads que pararam no meio (app fechado, rede caiu): continuam. */
    fun retomar(c: Context, itens: List<Baixados.Item>) {
        for (i in itens) {
            if (tarefas.containsKey(i.chave)) continue
            val arquivo = File(i.arquivo)
            val m = meta(arquivo)
            if (!m.exists()) continue
            val j = runCatching { JSONObject(m.readText()) }.getOrNull() ?: continue
            if (j.optBoolean("falhou")) continue
            val t = Tarefa(i.chave, j.optString("url"), arquivo, j.optString("titulo"))
            j.optJSONArray("feitos")?.let { a -> for (k in 0 until a.length()) t.feitos += a.getLong(k) }
            comecar(c, t)
        }
    }

    /** Tentar de novo um download que falhou. */
    fun tentarDeNovo(c: Context, item: Baixados.Item) {
        val m = meta(File(item.arquivo))
        val j = runCatching { JSONObject(m.readText()) }.getOrNull() ?: return
        m.writeText(j.put("falhou", false).toString())
        retomar(c, listOf(item))
    }

    fun cancelar(chave: String) {
        val t = tarefas.remove(chave) ?: return
        t.job?.cancel()
    }

    private fun comecar(c: Context, t: Tarefa) {
        tarefas[t.chave] = t
        t.situacao = DownloadManager.STATUS_RUNNING
        val app = c.applicationContext
        runCatching {
            val i = Intent(app, BaixadorServico::class.java)
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
        }
        t.job = escopo.launch {
            val ok = runCatching { baixar(t) }.onFailure { android.util.Log.w("SaimoTV", "download: ${t.titulo}", it) }.getOrDefault(false)
            if (!isActive) return@launch
            t.situacao = if (ok) DownloadManager.STATUS_SUCCESSFUL else DownloadManager.STATUS_FAILED
            if (ok) meta(t.arquivo).delete() else gravarMeta(t, falhou = true)
            tarefas.remove(t.chave)
            avisarFim(app, t, ok)
        }
    }

    // ---------- o download ----------

    private fun pedido(url: String, de: Long? = null, ate: Long? = null): Request {
        val b = Request.Builder().url(url).header("User-Agent", Playback.DEFAULT_USER_AGENT)
        if (de != null) b.header("Range", "bytes=$de-${ate ?: ""}")
        return b.build()
    }

    private suspend fun baixar(t: Tarefa): Boolean {
        // 1. Tamanho e se o servidor aceita faixas (e o endereço final, depois dos redirecionamentos).
        var final = t.url
        var aceitaFaixas = false
        cliente.newCall(pedido(t.url, 0, 0)).execute().use { r ->
            final = r.request.url.toString()
            if (r.code == 206) {
                aceitaFaixas = true
                t.total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1
            } else if (r.isSuccessful) {
                t.total = r.body?.contentLength() ?: -1
            } else {
                throw IOException("HTTP ${r.code}")
            }
        }
        if (!aceitaFaixas || t.total <= BLOCO) return baixarInteiro(t, final)

        // 2. Blocos: cada conexão pega o próximo bloco que falta.
        RandomAccessFile(t.arquivo, "rw").use { it.setLength(t.total) }
        val n = (t.total + BLOCO - 1) / BLOCO
        val fila = ConcurrentLinkedDeque<Long>()
        for (b in 0 until n) if (b !in t.feitos) fila.add(b)
        t.baixado.set(t.feitos.sumOf { tamanhoDoBloco(t, it) })
        gravarMeta(t)
        val ativas = AtomicInteger(0)
        val falhasSeguidas = AtomicInteger(0)
        val conexoes = List(MAX_CONEXOES) { i ->
            escopo.launch {
                // As conexões entram aos poucos: servidor que limita recusa só as extras.
                delay(i * 400L)
                ativas.incrementAndGet()
                RandomAccessFile(t.arquivo, "rw").use { raf ->
                    while (isActive) {
                        val bloco = fila.pollFirst() ?: break
                        try {
                            baixarBloco(t, final, bloco, raf)
                            t.feitos += bloco
                            falhasSeguidas.set(0)
                            if (bloco % 4 == 0L) gravarMeta(t)
                        } catch (e: RecusouConexao) {
                            fila.addFirst(bloco)
                            // Sobra ao menos uma conexão; as recusadas saem.
                            if (ativas.get() > 1) break else delay(3_000)
                        } catch (e: IOException) {
                            fila.addFirst(bloco)
                            if (falhasSeguidas.incrementAndGet() > 12) break
                            delay(1_500)
                        }
                    }
                }
                ativas.decrementAndGet()
            }
        }
        conexoes.forEach { it.join() }
        gravarMeta(t)
        return t.feitos.size.toLong() == n
    }

    private class RecusouConexao : IOException()

    private fun tamanhoDoBloco(t: Tarefa, b: Long) = minOf(BLOCO, t.total - b * BLOCO)

    private fun baixarBloco(t: Tarefa, url: String, bloco: Long, raf: RandomAccessFile) {
        val de = bloco * BLOCO
        val ate = de + tamanhoDoBloco(t, bloco) - 1
        cliente.newCall(pedido(url, de, ate)).execute().use { r ->
            if (r.code == 403 || r.code == 429 || r.code == 503 || r.code == 509) throw RecusouConexao()
            if (r.code != 206) throw IOException("HTTP ${r.code}")
            val corpo = r.body ?: throw IOException("sem corpo")
            val buf = ByteArray(256 * 1024)
            var pos = de
            var lidoNoBloco = 0L
            try {
                corpo.byteStream().use { ent ->
                    while (true) {
                        val n = ent.read(buf)
                        if (n < 0) break
                        synchronized(raf) { raf.seek(pos); raf.write(buf, 0, n) }
                        pos += n
                        lidoNoBloco += n
                        t.baixado.addAndGet(n.toLong())
                    }
                }
            } catch (e: IOException) {
                t.baixado.addAndGet(-lidoNoBloco)
                throw e
            }
            if (pos != ate + 1) { t.baixado.addAndGet(-lidoNoBloco); throw IOException("bloco incompleto") }
        }
    }

    /** Sem faixas: uma conexão, do começo ao fim. */
    private fun baixarInteiro(t: Tarefa, url: String): Boolean {
        t.baixado.set(0)
        t.feitos.clear()
        cliente.newCall(pedido(url)).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val corpo = r.body ?: throw IOException("sem corpo")
            if (t.total <= 0) t.total = corpo.contentLength()
            t.arquivo.outputStream().buffered(512 * 1024).use { saida ->
                corpo.byteStream().use { ent ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = ent.read(buf)
                        if (n < 0) break
                        saida.write(buf, 0, n)
                        t.baixado.addAndGet(n.toLong())
                    }
                }
            }
        }
        return t.total <= 0 || t.arquivo.length() == t.total
    }

    private fun gravarMeta(t: Tarefa, falhou: Boolean = false) {
        runCatching {
            val feitos = JSONArray(); t.feitos.sorted().forEach { feitos.put(it) }
            meta(t.arquivo).writeText(JSONObject().put("chave", t.chave).put("url", t.url).put("titulo", t.titulo)
                .put("total", t.total).put("feitos", feitos).put("falhou", falhou).toString())
        }
    }

    // ---------- notificação ----------

    fun notificacao(c: Context): Notification {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL, c.getString(R.string.celular_downloads), NotificationManager.IMPORTANCE_LOW))
        }
        val ativas = tarefas.values.filter { it.situacao == DownloadManager.STATUS_RUNNING }
        val total = ativas.sumOf { it.total.coerceAtLeast(0) }
        val feito = ativas.sumOf { it.baixado.get() }
        val abrir = PendingIntent.getActivity(c, 0, Intent(c, DownloadsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val titulo = ativas.singleOrNull()?.titulo ?: c.resources.getQuantityString(R.plurals.celular_baixando_n, ativas.size, ativas.size)
        return NotificationCompat.Builder(c, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(titulo)
            .setContentText(velocidadeTexto + (if (total > 0) " · ${feito * 100 / total}%" else ""))
            .setProgress(1000, if (total > 0) (feito * 1000 / total).toInt() else 0, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(abrir)
            .build()
    }

    @Volatile private var velocidadeTexto = ""

    /** O serviço pergunta a cada segundo: atualiza a velocidade e diz se ainda há o que baixar. */
    fun tique(c: Context, ultimoTotal: Long, segundos: Double): Pair<Boolean, Long> {
        val agora = tarefas.values.sumOf { it.baixado.get() }
        val bps = ((agora - ultimoTotal).coerceAtLeast(0) / segundos)
        velocidadeTexto = if (bps >= 1_000_000) "%.1f MB/s".format(bps / 1_000_000) else "%.0f KB/s".format(bps / 1_000)
        return tarefas.values.any { it.situacao == DownloadManager.STATUS_RUNNING } to agora
    }

    private fun avisarFim(c: Context, t: Tarefa, ok: Boolean) {
        val nm = c.getSystemService(NotificationManager::class.java)
        notificacao(c)
        val abrir = PendingIntent.getActivity(c, 0, Intent(c, DownloadsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(t.chave.hashCode(), NotificationCompat.Builder(c, CANAL)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(t.titulo)
            .setContentText(c.getString(if (ok) R.string.celular_download_pronto else R.string.celular_download_falhou))
            .setAutoCancel(true)
            .setContentIntent(abrir)
            .build())
    }

    internal const val ID_NOTIFICACAO = NOTIF

    fun algumAtivo() = tarefas.values.any { it.situacao == DownloadManager.STATUS_RUNNING }

    internal suspend fun pararTudo() { tarefas.values.mapNotNull { it.job }.forEach { it.cancelAndJoin() } }
}

/** Mantém os downloads vivos com o app em segundo plano (notificação de andamento). */
class BaixadorServico : Service() {
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = BaixadorRapido.notificacao(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(BaixadorRapido.ID_NOTIFICACAO, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(BaixadorRapido.ID_NOTIFICACAO, n)
        }
        if (escopo.coroutineContext[Job]?.children?.any() != true) {
            escopo.launch {
                var ultimo = 0L
                var t0 = System.nanoTime()
                while (true) {
                    delay(1_000)
                    val agora = System.nanoTime()
                    val (ativo, total) = BaixadorRapido.tique(this@BaixadorServico, ultimo, (agora - t0) / 1e9)
                    ultimo = total; t0 = agora
                    if (!ativo) break
                    getSystemService(NotificationManager::class.java).notify(BaixadorRapido.ID_NOTIFICACAO, BaixadorRapido.notificacao(this@BaixadorServico))
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        escopo.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }
}
