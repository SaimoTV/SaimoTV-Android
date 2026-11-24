package br.com.saimo.tv.celular

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.AddonsStore
import br.com.saimo.tv.DebridStore
import br.com.saimo.tv.SincroniaConnect
import br.com.saimo.tv.semDerrubar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * O celular como controle da TV pelo Saimo Connect (o mesmo protocolo do app
 * antigo e do Mac/Windows): acha a TV na rede (`GET :8999/info`), conecta no
 * WebSocket (`/ws`) com `hello {cid, name, pin}` e manda comandos. A TV
 * responde `welcome`, `pending` (pede o código mostrado nela), `state`,
 * `textRequest`, `pos` (o ponto de cada tela, para o som no fone) e `dados`.
 */
@UnstableApi
internal object ConnectCliente {

    const val PORTA = 8999

    data class Tv(val id: String, val nome: String, val ip: String, val versao: String = "")

    enum class Situacao { DESCONECTADO, CONECTANDO, PEDINDO_CODIGO, CONECTADO }

    interface Ouvinte {
        fun aoMudar() {}
        fun aoPedirTexto(dica: String, valor: String) {}
    }

    private const val PREFS = "connect_celular"
    private val principal = Handler(Looper.getMainLooper())
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(900, TimeUnit.MILLISECONDS).readTimeout(2, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS).build()

    private lateinit var app: Context
    private val ouvintes = mutableSetOf<Ouvinte>()

    @Volatile var situacao = Situacao.DESCONECTADO; private set
    @Volatile var tv: Tv? = null; private set
    @Volatile var codigo: String? = null; private set
    @Volatile var estado: JSONObject? = null; private set
    @Volatile var procurando = false; private set
    val encontradas = linkedMapOf<String, Tv>()

    private var ws: WebSocket? = null
    private var pinEnviado: String? = null
    private var querConectado = false
    private var tentativas = 0

    fun iniciar(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        // Mudou algo aqui (favorito, onde parou): vai à TV em alguns segundos.
        br.com.saimo.tv.Connect.aoMudarLocal = {
            val atual = tv
            if (conectado && atual != null && sincronizaCom(atual.id) == true) {
                principal.removeCallbacks(mandarDepois); principal.postDelayed(mandarDepois, 5000)
            }
        }
        // A última TV volta sozinha ao abrir o app.
        prefs().getString("ultima", null)?.let { j -> runCatching { JSONObject(j) }.getOrNull()?.let {
            val t = Tv(it.getString("id"), it.getString("nome"), it.getString("ip"))
            encontradas[t.id] = t
            conectar(t)
        } }
    }

    fun assinar(o: Ouvinte) { ouvintes += o }
    fun cancelar(o: Ouvinte) { ouvintes -= o }
    private fun avisar() = principal.post { ouvintes.toList().forEach { runCatching { it.aoMudar() } } }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cid: String get() = prefs().getString("cid", null) ?: UUID.randomUUID().toString().also { prefs().edit().putString("cid", it).apply() }
    private val nomeDoCelular: String get() = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".take(40)

    // ---------- achar a TV ----------

    /** Varre a rede do Wi-Fi (e as faixas de casa mais comuns) atrás de `/info`. */
    fun procurar() {
        if (procurando) return
        procurando = true
        avisar()
        escopo.launch(semDerrubar) {
            val redes = linkedSetOf<String>()
            ipDoCelular()?.substringBeforeLast('.')?.let { redes += it }
            encontradas.values.forEach { redes += it.ip.substringBeforeLast('.') }
            redes += listOf("192.168.1", "192.168.0", "192.168.15", "192.168.18", "10.0.0")
            val limite = Semaphore(48)
            redes.take(4).flatMap { rede -> (1..254).map { "$rede.$it" } }
                .map { ip -> async { limite.withPermit { testar(ip) } } }.awaitAll()
            procurando = false
            avisar()
        }
    }

    /** O IP digitado à mão (TV em outra faixa da rede). */
    suspend fun testarIp(ip: String): Tv? = withContext(Dispatchers.IO) { testar(ip.trim()) }

    private fun testar(ip: String): Tv? = runCatching {
        http.newCall(Request.Builder().url("http://$ip:$PORTA/info").build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val j = JSONObject(r.body.string())
            if (j.optString("app") != "saimo-tv") return@use null
            Tv(j.optString("id").ifBlank { ip }, j.optString("name").ifBlank { "Saimo TV ($ip)" }, ip, j.optString("version")).also {
                encontradas[it.id] = it
                avisar()
            }
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun ipDoCelular(): String? = runCatching {
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val n = wifi.connectionInfo.ipAddress
        if (n == 0) null else "${n and 0xff}.${n shr 8 and 0xff}.${n shr 16 and 0xff}.${n shr 24 and 0xff}"
    }.getOrNull()

    // ---------- conexão ----------

    fun conectar(alvo: Tv, pin: String? = null) {
        ws?.close(1000, null)
        tv = alvo
        querConectado = true
        pinEnviado = pin
        situacao = Situacao.CONECTANDO
        avisar()
        val novo = http.newWebSocket(Request.Builder().url("ws://${alvo.ip}:$PORTA/ws").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (ws !== webSocket) return
                enviar(JSONObject().put("t", "hello").put("cid", cid).put("name", nomeDoCelular).apply { pin?.let { put("pin", it) } })
                repeat(6) { i -> principal.postDelayed({ ping() }, 150L * i) }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (ws !== webSocket) return
                runCatching { tratar(JSONObject(text), alvo) }.onFailure { Log.w("SaimoTV", "connect: mensagem", it) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (ws === webSocket) caiu() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (ws === webSocket) caiu() }
        })
        ws = novo
    }

    fun desconectar() {
        querConectado = false
        ws?.close(1000, null); ws = null
        situacao = Situacao.DESCONECTADO
        estado = null
        prefs().edit().remove("ultima").apply()
        SomDaTv.parar(app)
        avisar()
    }

    fun confirmarCodigo(pin: String) = tv?.let { conectar(it, pin) }

    private fun caiu() {
        ws = null
        situacao = Situacao.DESCONECTADO
        avisar()
        // Wi-Fi oscilou ou a TV fechou o app: tenta de novo, cada vez mais devagar.
        val alvo = tv ?: return
        if (!querConectado) return
        tentativas++
        principal.postDelayed({ if (querConectado && ws == null) conectar(alvo, pinEnviado) }, (2000L * tentativas).coerceAtMost(20_000))
    }

    private fun tratar(msg: JSONObject, alvo: Tv) {
        when (msg.optString("t")) {
            "welcome" -> {
                tentativas = 0
                situacao = Situacao.CONECTADO
                codigo = null
                val nome = msg.optJSONObject("tv")?.optString("name")?.takeIf { it.isNotBlank() } ?: alvo.nome
                val id = msg.optJSONObject("tv")?.optString("id")?.takeIf { it.isNotBlank() } ?: alvo.id
                tv = alvo.copy(id = id, nome = nome)
                prefs().edit().putString("ultima", JSONObject().put("id", id).put("nome", nome).put("ip", alvo.ip).toString()).apply()
                if (sincronizaCom(id) == true) mandarDados()
                SomDaTv.aoReconectar(app)
                avisar()
            }
            "pending" -> {
                situacao = Situacao.PEDINDO_CODIGO
                val pin = msg.optString("pin").takeIf { it.isNotBlank() }
                codigo = pin
                // A TV mandou o código: confirma sozinho, como o app antigo.
                if (pin != null && pinEnviado != pin) { pinEnviado = pin; enviar(JSONObject().put("t", "hello").put("cid", cid).put("name", nomeDoCelular).put("pin", pin)) }
                avisar()
            }
            "denied" -> { desconectar() }
            "state" -> { estado = msg; avisar() }
            "textRequest" -> principal.post { ouvintes.toList().forEach { it.aoPedirTexto(msg.optString("hint", "Buscar"), msg.optString("value")) } }
            "pong" -> if (msg.has("c0")) SomDaTv.registrarPong(SystemClock.elapsedRealtime() - msg.optLong("c0"))
            "pos" -> msg.optJSONArray("screens")?.let { SomDaTv.registrarPosicoes(it) }
            "dados" -> if (tv?.let { sincronizaCom(it.id) } == true) escopo.launch(semDerrubar) { SincroniaConnect.aplicar(app, msg) }
        }
    }

    private fun ping() = enviar(JSONObject().put("t", "ping").put("c0", SystemClock.elapsedRealtime()))

    fun enviar(j: JSONObject): Boolean = ws?.send(j.toString()) == true

    // ---------- comandos ----------

    fun tecla(codigo: String) = enviar(JSONObject().put("t", "key").put("code", codigo))
    fun volume(delta: Int) = enviar(JSONObject().put("t", "volume").put("delta", delta))
    fun mudo(ligar: Boolean) = enviar(JSONObject().put("t", "volume").put("mute", ligar))
    fun texto(valor: String) = enviar(JSONObject().put("t", "text").put("value", valor))
    fun abrir(tela: String) = enviar(JSONObject().put("t", "abrir").put("tela", tela))
    fun favorito() = enviar(JSONObject().put("t", "favorito"))
    fun anterior() = enviar(JSONObject().put("t", "anterior"))
    fun fonte(delta: Int) = enviar(JSONObject().put("t", "fonte").put("delta", delta))
    fun timer(min: Int) = enviar(JSONObject().put("t", "timer").put("min", min))
    fun pausar() = enviar(JSONObject().put("t", "playPause"))
    fun pular(deltaMs: Long) = enviar(JSONObject().put("t", "seek").put("delta", deltaMs))
    fun somNoCelular(tela: String) = enviar(JSONObject().put("t", "phoneAudio").put("src", tela))

    // ---------- dados (favoritos, onde parou, listas) com esta TV ----------

    /** Nulo: ainda não perguntou para esta TV. */
    fun sincronizaCom(id: String): Boolean? = if (prefs().contains("sinc:$id")) prefs().getBoolean("sinc:$id", false) else null

    fun escolherSincronia(id: String, sim: Boolean) {
        prefs().edit().putBoolean("sinc:$id", sim).apply()
        if (sim) mandarDados()
        avisar()
    }

    private val mandarDepois = Runnable { mandarDados() }

    fun mandarDados() {
        escopo.launch(semDerrubar) {
            val pacote = SincroniaConnect.pacote(app)
            SincroniaConnect.anexarAddonsEDebrid(pacote, AddonsStore.exportarJsonArray(),
                DebridStore.sincronizarConnectAtivo(), if (DebridStore.sincronizarConnectAtivo()) DebridStore.exportarJson(true) else null)
            enviar(pacote.put("t", "dados"))
        }
    }

    val conectado: Boolean get() = situacao == Situacao.CONECTADO

    /** As telas da TV (uma, ou duas na multi tela), do último `state`. */
    fun telas(): List<JSONObject> {
        val e = estado ?: return emptyList()
        val arr = e.optJSONArray("screens") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    @Suppress("unused") private fun JSONArray.objetos() = (0 until length()).mapNotNull { optJSONObject(it) }
}
