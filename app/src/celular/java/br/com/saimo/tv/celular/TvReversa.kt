package br.com.saimo.tv.celular

import android.content.Context
import android.util.Base64
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Saimo Connect com TVs Samsung e LG (o mesmo do app antigo).
 *
 * O app dessas TVs é web e não pode abrir porta. Então o celular abre a porta
 * 8999 e a TV se liga a ele (`ws://<celular>:8999/tv`). Para a TV saber o
 * endereço, o celular abre o Saimo nela pelo controle oficial da marca:
 * - LG webOS: SSAP (`ws://tv:3000`); na primeira vez a TV pergunta "Permitir?"
 *   e a chave fica guardada;
 * - Samsung Tizen: controle remoto (`ws://tv:8001`); na primeira vez a TV
 *   pergunta "Permitir?" e o token fica guardado.
 * O Saimo abre na TV com `saimoConnect=<ip do celular>:8999` e liga sozinho.
 * Nada passa pela nuvem: só a rede de casa.
 */
internal object TvReversa {

    const val PORTA = 8999
    private const val APP_LG = "br.com.saimo.tv"
    private const val APP_SAMSUNG = "SaimoTV001.SaimoTV"
    private const val PREFS = "connect_reverso"

    /** VEGA: Fire TV novo (Vega OS). Ele mesmo procura o celular na rede e liga; não há como abrir o app nele daqui. */
    enum class Marca { LG, SAMSUNG, VEGA }

    /** Fire TV (Vega) que ligou sozinho na porta do celular e disse quem é (tvhello). */
    @Volatile var aoChegarVega: ((Conexao, JSONObject) -> Unit)? = null
    @Volatile private var salao = false

    /** Uma TV ligada na porta do celular. */
    class Conexao(val ip: String) : ConnectCliente.Canal {
        @Volatile var socket: Socket? = null
        @Volatile var aberta = false
        @Volatile var fechada = false
        /** Veio sozinha (Fire TV Vega), sem o celular ter mandado abrir. */
        @Volatile var daSala = false
        /** O tvhello que a TV mandou (nome, id, plataforma). */
        @Volatile var apresentacao: JSONObject? = null
        var aoAbrir: (() -> Unit)? = null
        var aoMensagem: ((String) -> Unit)? = null
        var aoFechar: (() -> Unit)? = null

        /** Escrita fora da thread principal (o Android derruba rede nela) e em ordem. */
        private val escritor = java.util.concurrent.Executors.newSingleThreadExecutor()

        override fun enviar(texto: String): Boolean {
            val s = socket ?: return false
            if (!aberta || fechada) return false
            escritor.execute { runCatching { synchronized(this) { escreverQuadro(s.getOutputStream(), 0x1, texto.toByteArray()) } } }
            return true
        }

        override fun fechar() {
            if (fechada) return
            fechada = true
            runCatching { socket?.getOutputStream()?.write(byteArrayOf(0x88.toByte(), 0)) }
            runCatching { socket?.close() }
            esperando.remove(ip)
            aoFechar?.invoke()
        }

        fun ligar(s: Socket, entrada: InputStream) {
            socket = s
            Thread({
                runCatching { lerQuadros(entrada) }
                if (aberta && !fechada) fechar()
                else socket = null // caiu antes de se apresentar: espera ela tentar de novo
            }, "saimo-tv-reversa").apply { isDaemon = true; start() }
        }

        private fun lerQuadros(e: InputStream) {
            val pedaco = ByteArrayOutputStream()
            while (true) {
                val b0 = e.read(); if (b0 < 0) return
                val b1 = e.read(); if (b1 < 0) return
                val fin = b0 and 0x80 != 0
                val op = b0 and 0x0f
                val mascarado = b1 and 0x80 != 0
                var n = (b1 and 0x7f).toLong()
                if (n == 126L) n = ((e.read() shl 8) or e.read()).toLong()
                else if (n == 127L) { n = 0; repeat(8) { n = (n shl 8) or e.read().toLong() } }
                val mascara = if (mascarado) ByteArray(4).also { lerTudo(e, it) } else null
                val dados = ByteArray(n.toInt()).also { lerTudo(e, it) }
                if (mascara != null) for (i in dados.indices) dados[i] = (dados[i].toInt() xor mascara[i % 4].toInt()).toByte()
                when (op) {
                    0x8 -> return
                    0x9 -> synchronized(this) { socket?.getOutputStream()?.let { escreverQuadro(it, 0xA, dados) } }
                    0x1, 0x0 -> {
                        pedaco.write(dados)
                        if (fin) { val texto = pedaco.toString("UTF-8"); pedaco.reset(); mensagem(texto) }
                    }
                }
            }
        }

        private fun mensagem(texto: String) {
            // A TV se apresenta primeiro (tvhello); só então o Connect manda o hello dele.
            if (!aberta) {
                val j = runCatching { JSONObject(texto) }.getOrNull()
                if (j?.optString("t") == "tvhello") {
                    aberta = true
                    apresentacao = j
                    if (daSala && aoAbrir == null) aoChegarVega?.invoke(this, j) else aoAbrir?.invoke()
                    return
                }
            }
            aoMensagem?.invoke(texto)
        }
    }

    private val esperando = ConcurrentHashMap<String, Conexao>()
    @Volatile private var servidor: ServerSocket? = null
    private val http = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()

    /**
     * Para o `wss://` do controle das TVs (LG 3001, Samsung 8002): o certificado é
     * da própria TV, sem autoridade conhecida. Só é usado com o IP da TV na rede de casa.
     */
    private val httpDaTv: OkHttpClient by lazy {
        val confia = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val ssl = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(confia), java.security.SecureRandom()) }
        http.newBuilder().sslSocketFactory(ssl.socketFactory, confia).hostnameVerifier { _, _ -> true }.build()
    }

    /** Não deu nem para abrir a conexão (porta fechada): vale tentar a outra porta. */
    private class SemConexao(msg: String) : Exception(msg)

    private fun garantirServidor() {
        if (servidor?.isClosed == false) return
        val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORTA)) } }
            .onFailure { Log.w("SaimoTV", "connect reverso: porta $PORTA ocupada", it) }.getOrNull() ?: return
        servidor = s
        Thread({
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                Thread({ atender(c) }, "saimo-tv-reversa-entrada").apply { isDaemon = true; start() }
            }
        }, "saimo-tv-reversa-porta").apply { isDaemon = true; start() }
    }

    private fun atender(c: Socket) = runCatching {
        val e = c.getInputStream()
        val cab = StringBuilder()
        while (!cab.endsWith("\r\n\r\n")) { val b = e.read(); if (b < 0 || cab.length > 8192) { c.close(); return@runCatching }; cab.append(b.toChar()) }
        val texto = cab.toString()
        val chave = Regex("sec-websocket-key:\\s*(\\S+)", RegexOption.IGNORE_CASE).find(texto)?.groupValues?.get(1)
        val caminho = Regex("^GET\\s+(\\S+)").find(texto)?.groupValues?.get(1).orEmpty()
        val o = c.getOutputStream()
        if (chave == null || !caminho.startsWith("/tv")) {
            // A TV procurando celular na rede: diz quem é.
            o.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n{\"app\":\"saimo-celular\"}".toByteArray())
            c.close(); return@runCatching
        }
        // Entra a TV que este celular mandou abrir ou, com a sala aberta, um Fire TV (Vega) que achou o celular.
        val ip = c.inetAddress.hostAddress?.removePrefix("::ffff:").orEmpty()
        val alvo = esperando[ip]?.takeIf { !it.fechada } ?: if (salao) Conexao(ip).also { it.daSala = true; esperando[ip] = it } else run { c.close(); return@runCatching }
        val aceite = Base64.encodeToString(MessageDigest.getInstance("SHA-1").digest((chave + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()), Base64.NO_WRAP)
        o.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $aceite\r\n\r\n".toByteArray())
        o.flush()
        alvo.ligar(c, e)
    }

    fun parar() {
        esperando.values.forEach { it.fechar() }
        esperando.clear()
        runCatching { servidor?.close() }
        servidor = null
        // O Fire TV (Vega) procura o celular a qualquer hora: a porta volta a ficar aberta para ele.
        if (salao) garantirServidor()
    }

    /** Deixa a 8999 aberta para o Fire TV (Vega) achar o celular e ligar sozinho. */
    fun abrirSalao() {
        salao = true
        garantirServidor()
    }

    // ---------- abrir o Saimo na TV ----------

    /**
     * Abre o Saimo na TV e espera ela ligar na porta do celular. [aoFalhar]
     * diz o motivo (TV sem o Saimo, recusou, não respondeu em 45 s).
     */
    fun abrir(c: Context, tvIp: String, marca: Marca, ipDoCelular: String, aoFalhar: (String) -> Unit): Conexao {
        garantirServidor()
        esperando[tvIp]?.fechar()
        val conexao = Conexao(tvIp)
        esperando[tvIp] = conexao
        val endereco = "$ipDoCelular:$PORTA"
        // Fire TV (Vega): não dá para abrir o app nele daqui; ele mesmo acha o celular e liga.
        if (marca != Marca.VEGA) Thread({
            runCatching { if (marca == Marca.LG) abrirNaLg(c, tvIp, endereco) else abrirNaSamsung(c, tvIp, endereco) }
                .onFailure { aoFalhar(it.message ?: "erro") }
        }, "saimo-abrir-tv").apply { isDaemon = true; start() }
        // A TV tem 45 s para abrir o app e ligar.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!conexao.aberta && !conexao.fechada) { aoFalhar("a TV não respondeu"); conexao.fechar() }
        }, 45_000)
        return conexao
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Abre um WebSocket e espera mensagens até [ok] devolver verdadeiro (ou falhar). */
    private fun conversar(url: String, primeira: String?, prazoMs: Long, tratar: (WebSocket, JSONObject) -> Boolean?) {
        val trava = Object()
        var resultado: Result<Unit>? = null
        var abriu = false
        val cliente = if (url.startsWith("wss://")) httpDaTv else http
        val ws = cliente.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { abriu = true; primeira?.let { webSocket.send(it) } }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val j = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (runCatching { tratar(webSocket, j) }.getOrElse { synchronized(trava) { resultado = Result.failure(it); trava.notifyAll() }; null }) {
                    true -> synchronized(trava) { resultado = Result.success(Unit); trava.notifyAll() }
                    else -> {}
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                synchronized(trava) {
                    if (resultado == null) resultado = Result.failure(if (abriu) Exception("não deu para falar com a TV") else SemConexao("não deu para falar com a TV"))
                    trava.notifyAll()
                }
            }
        })
        synchronized(trava) { if (resultado == null) trava.wait(prazoMs) }
        ws.close(1000, null)
        (resultado ?: Result.failure(Exception("sem resposta da TV"))).getOrThrow()
    }

    private fun abrirNaLg(c: Context, tvIp: String, endereco: String) {
        val chave = prefs(c).getString("lg:$tvIp", null)
        val manifesto = JSONObject().put("manifestVersion", 1).put("appVersion", "1.0")
            .put("permissions", org.json.JSONArray(listOf("LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS")))
        val registro = JSONObject().put("type", "register").put("id", "registro")
            .put("payload", JSONObject().put("forcePairing", false).put("pairingType", "PROMPT").put("manifest", manifesto).apply { chave?.let { put("client-key", it) } })
        // Até 60 s: a pessoa precisa aceitar na TV na primeira vez. LG com sistema novo
        // fechou a porta 3000 (sem criptografia) e só atende na 3001 (wss).
        emOrdem(listOf("ws://$tvIp:3000", "wss://$tvIp:3001")) { url -> conversarLg(c, url, tvIp, registro, endereco) }
    }

    /** Tenta cada endereço; passa ao seguinte só se a porta nem abriu. */
    private fun emOrdem(urls: List<String>, tentar: (String) -> Unit) {
        var erro: Throwable? = null
        for (u in urls) {
            try { tentar(u); return } catch (e: SemConexao) { erro = e }
        }
        throw erro ?: Exception("não deu para falar com a TV")
    }

    private fun conversarLg(c: Context, url: String, tvIp: String, registro: JSONObject, endereco: String) {
        conversar(url, registro.toString(), 60_000) { ws, m ->
            when {
                m.optString("type") == "registered" -> {
                    m.optJSONObject("payload")?.optString("client-key")?.takeIf { it.isNotBlank() }?.let { prefs(c).edit().putString("lg:$tvIp", it).apply() }
                    ws.send(JSONObject().put("type", "request").put("id", "abrir").put("uri", "ssap://system.launcher/launch")
                        .put("payload", JSONObject().put("id", APP_LG).put("params", JSONObject().put("saimoConnect", endereco))).toString())
                    null
                }
                m.optString("id") == "abrir" ->
                    if (m.optString("type") == "error") throw Exception(m.optJSONObject("payload")?.optString("errorText")?.ifBlank { null } ?: "o Saimo não está instalado nesta TV") else true
                m.optString("type") == "error" && m.optString("id") == "registro" -> throw Exception("a TV recusou")
                else -> null
            }
        }
    }

    private fun abrirNaSamsung(c: Context, tvIp: String, endereco: String) {
        // Samsung de 2018 em diante só atende o controle na 8002 (wss); as mais antigas, na 8001.
        emOrdem(listOf("wss://$tvIp:8002", "ws://$tvIp:8001")) { base -> conversarSamsung(c, base, tvIp, endereco) }
    }

    private fun conversarSamsung(c: Context, base: String, tvIp: String, endereco: String) {
        val token = prefs(c).getString("samsung:$tvIp", null)
        val nome = Base64.encodeToString("Saimo TV (celular)".toByteArray(), Base64.NO_WRAP)
        val url = "$base/api/v2/channels/samsung.remote.control?name=$nome" + (token?.let { "&token=$it" } ?: "")
        conversar(url, null, 60_000) { ws, m ->
            when (m.optString("event")) {
                "ms.channel.connect" -> {
                    m.optJSONObject("data")?.optString("token")?.takeIf { it.isNotBlank() }?.let { prefs(c).edit().putString("samsung:$tvIp", it).apply() }
                    ws.send(JSONObject().put("method", "ms.channel.emit").put("params", JSONObject()
                        .put("event", "ed.apps.launch").put("to", "host")
                        .put("data", JSONObject().put("appId", APP_SAMSUNG).put("action_type", "DEEP_LINK").put("metaTag", "saimoConnect=$endereco"))).toString())
                    // A TV não responde ao pedido de abrir: dá um tempo e segue.
                    Thread.sleep(1500); true
                }
                "ms.channel.unauthorized" -> throw Exception("a TV recusou (em Ajustes > Geral > Gerenciador de dispositivos externos, permita o celular)")
                "ms.channel.timeOut" -> throw Exception("ninguém aceitou o pedido na TV a tempo")
                else -> null
            }
        }
    }

    /** É uma TV LG ou Samsung (com o controle pela rede ligado)? */
    fun marcaDaTv(ip: String, rapido: OkHttpClient): Pair<Marca, String>? {
        runCatching {
            rapido.newCall(Request.Builder().url("http://$ip:8001/api/v2/").build()).execute().use { r ->
                if (r.isSuccessful) {
                    val j = JSONObject(r.body.string())
                    val dev = j.optJSONObject("device")
                    if (Regex("samsung", RegexOption.IGNORE_CASE).containsMatchIn((dev?.optString("type") ?: j.optString("type")))) {
                        return Marca.SAMSUNG to (dev?.optString("name")?.ifBlank { null } ?: j.optString("name").ifBlank { "TV Samsung" })
                    }
                }
            }
        }
        // LG: a porta do SSAP aberta (3000; nas de sistema novo, só a 3001).
        for (porta in intArrayOf(3000, 3001)) {
            if (runCatching { Socket().use { it.connect(InetSocketAddress(ip, porta), 600) } }.isSuccess) return Marca.LG to "TV LG"
        }
        return null
    }

    private fun lerTudo(e: InputStream, b: ByteArray) {
        var lido = 0
        while (lido < b.size) { val n = e.read(b, lido, b.size - lido); if (n < 0) throw java.io.EOFException(); lido += n }
    }

    private fun escreverQuadro(o: OutputStream, op: Int, dados: ByteArray) {
        val cab = ByteArrayOutputStream()
        cab.write(0x80 or op)
        when {
            dados.size < 126 -> cab.write(dados.size)
            dados.size < 65536 -> { cab.write(126); cab.write(dados.size shr 8); cab.write(dados.size and 0xff) }
            else -> { cab.write(127); for (i in 7 downTo 0) cab.write(((dados.size.toLong() shr (8 * i)) and 0xff).toInt()) }
        }
        o.write(cab.toByteArray()); o.write(dados); o.flush()
    }
}
