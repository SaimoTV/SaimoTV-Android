package br.com.saimo.tv.celular

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.AddonsStore
import br.com.saimo.tv.DebridStore
import br.com.saimo.tv.R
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
 * `textRequest`, `episodios`, `pos` (o ponto de cada tela, para o som no fone)
 * e `dados`. TVs Samsung e LG ligam de volta no celular ([TvReversa]).
 */
@UnstableApi
internal object ConnectCliente {

    const val PORTA = 8999

    data class Tv(val id: String, val nome: String, val ip: String, val versao: String = "", val marca: TvReversa.Marca? = null)

    enum class Situacao { DESCONECTADO, CONECTANDO, PEDINDO_CODIGO, CONECTADO }

    /** O que vai e vem com cada TV (perguntado na primeira conexão, mudável no Connect). */
    data class Escolha(val favoritos: Boolean, val listas: Boolean, val addons: Boolean, val historico: Boolean) {
        val alguma: Boolean get() = favoritos || listas || addons || historico
        companion object { val TUDO = Escolha(true, true, true, true); val NADA = Escolha(false, false, false, false) }
    }

    /** O fio até a TV: WebSocket comum ou a TV ligada de volta no celular. */
    interface Canal { fun enviar(texto: String): Boolean; fun fechar() }

    interface Ouvinte {
        fun aoMudar() {}
        fun aoPedirTexto(dica: String, valor: String) {}
        fun aoTerminarTexto() {}
        fun aoChegarEpisodios(temporada: Int, lista: JSONArray) {}
        fun aoFalhar(motivo: String) {}
    }

    private const val PREFS = "connect_celular"
    private const val CANAL_NOTIF = "connect"
    private const val ID_NOTIF = 4420
    private val principal = Handler(Looper.getMainLooper())
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rapido = OkHttpClient.Builder().connectTimeout(800, TimeUnit.MILLISECONDS).readTimeout(1500, TimeUnit.MILLISECONDS).build()
    private val http = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS).build()

    private lateinit var app: Context
    private val ouvintes = mutableSetOf<Ouvinte>()

    @Volatile var situacao = Situacao.DESCONECTADO; private set
    @Volatile var tv: Tv? = null; private set
    @Volatile var codigo: String? = null; private set
    @Volatile var estado: JSONObject? = null; private set
    @Volatile var procurando = false; private set
    val encontradas = linkedMapOf<String, Tv>()
    /** Fire TV (Vega) já ligados na porta do celular, esperando a escolha. */
    private val prontasVega = java.util.concurrent.ConcurrentHashMap<String, TvReversa.Conexao>()
    /** Uma TV nova pede a escolha do que sincronizar. */
    @Volatile var perguntarSincronia: Tv? = null; private set

    private var canal: Canal? = null
    private var pinEnviado: String? = null
    private var querConectado = false
    private var tentativas = 0

    fun iniciar(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        // Mudou algo aqui (favorito, onde parou, listas): vai à TV em alguns segundos.
        br.com.saimo.tv.Connect.aoMudarLocal = {
            if (conectado && escolha()?.alguma == true) { principal.removeCallbacks(mandarDepois); principal.postDelayed(mandarDepois, 5000) }
        }
        // Fire TV (Vega): a porta fica aberta; quando ele acha o celular e liga, aparece na lista
        // (e, se for a última TV usada, conecta sozinho).
        TvReversa.aoChegarVega = { c, j ->
            val info = j.optJSONObject("tv")
            val id = info?.optString("id")?.takeIf { it.isNotBlank() } ?: "vega-${c.ip}"
            val t = Tv(id, info?.optString("name")?.takeIf { it.isNotBlank() } ?: "Fire TV", c.ip, marca = TvReversa.Marca.VEGA)
            encontradas[t.id] = t
            prontasVega[c.ip] = c
            avisar()
            val ultima = runCatching { JSONObject(prefs().getString("ultima", null) ?: "") }.getOrNull()
            val ehAUltima = ultima?.optString("id") == t.id || (ultima?.optString("marca") == "VEGA" && ultima.optString("ip") == c.ip)
            if (canal == null && (ehAUltima || (querConectado && tv?.ip == c.ip))) principal.post { conectar(t) }
        }
        TvReversa.abrirSalao()
        // A última TV volta sozinha ao abrir o app.
        prefs().getString("ultima", null)?.let { j -> runCatching { JSONObject(j) }.getOrNull()?.let {
            val t = Tv(it.getString("id"), it.getString("nome"), it.getString("ip"),
                marca = it.optString("marca").takeIf { m -> m.isNotBlank() }?.let { m -> TvReversa.Marca.valueOf(m) })
            encontradas[t.id] = t
            // TV Samsung/LG: abrir o app nela sem a pessoa pedir seria intrusivo.
            if (t.marca == null) conectar(t)
        } }
    }

    /** O que fazer assim que a TV responder ao pareamento ("transmitir" escolhido sem TV conectada). */
    @Volatile private var acaoPendente: (() -> Unit)? = null

    fun depoisDeConectar(acao: () -> Unit) { if (conectado) principal.post(acao) else acaoPendente = acao }

    /** Há uma TV lembrada (pareada antes)? O botão flutuante aparece por ela, mesmo desconectado. */
    fun temUltima(): Boolean = prefs().getString("ultima", null) != null

    /** Tenta de novo a última TV (inclusive Samsung/LG, que não voltam sozinhas ao abrir o app). */
    fun reconectarUltima(): Boolean {
        if (conectado || situacao == Situacao.CONECTANDO) return conectado
        val j = prefs().getString("ultima", null) ?: return false
        val o = runCatching { JSONObject(j) }.getOrNull() ?: return false
        val t = Tv(o.getString("id"), o.getString("nome"), o.getString("ip"),
            marca = o.optString("marca").takeIf { m -> m.isNotBlank() }?.let { m -> TvReversa.Marca.valueOf(m) })
        encontradas[t.id] = t
        conectar(t)
        return true
    }

    fun assinar(o: Ouvinte) { ouvintes += o }
    fun cancelar(o: Ouvinte) { ouvintes -= o }
    private fun avisar() = principal.post { ouvintes.toList().forEach { runCatching { it.aoMudar() } } }
    private fun paraTodos(f: (Ouvinte) -> Unit) = principal.post { ouvintes.toList().forEach { runCatching { f(it) } } }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cid: String get() = prefs().getString("cid", null) ?: UUID.randomUUID().toString().also { prefs().edit().putString("cid", it).apply() }
    private val nomeDoCelular: String get() = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".take(40)

    // ---------- achar a TV ----------

    /** Varre a rede do Wi-Fi (e as faixas de casa mais comuns) atrás de `/info`, Samsung e LG. */
    fun procurar() {
        if (procurando) return
        procurando = true
        avisar()
        escopo.launch(semDerrubar) {
            val meuIp = ipDoCelular()
            val redes = linkedSetOf<String>()
            meuIp?.substringBeforeLast('.')?.let { redes += it }
            encontradas.values.forEach { redes += it.ip.substringBeforeLast('.') }
            redes += listOf("192.168.1", "192.168.0", "192.168.15", "192.168.18", "10.0.0")
            val limite = Semaphore(48)
            redes.take(4).flatMap { rede -> (1..254).map { "$rede.$it" } }.filter { it != meuIp }
                .map { ip -> async { limite.withPermit { testar(ip, comMarca = false) } } }.awaitAll()
            // Samsung e LG só na rede do próprio Wi-Fi (são mais lentas de testar).
            meuIp?.substringBeforeLast('.')?.let { rede ->
                (1..254).map { "$rede.$it" }.filter { it != meuIp && encontradas.values.none { t -> t.ip == it } }
                    .map { ip -> async { limite.withPermit { marca(ip) } } }.awaitAll()
            }
            procurando = false
            avisar()
        }
    }

    /** O IP digitado à mão (TV em outra faixa da rede). */
    suspend fun testarIp(ip: String): Tv? = withContext(Dispatchers.IO) { testar(ip.trim(), comMarca = true) }

    private fun testar(ip: String, comMarca: Boolean): Tv? = runCatching {
        rapido.newCall(Request.Builder().url("http://$ip:$PORTA/info").build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val j = JSONObject(r.body.string())
            if (j.optString("app") != "saimo-tv") return@use null
            Tv(j.optString("id").ifBlank { ip }, j.optString("name").ifBlank { "Saimo TV ($ip)" }, ip, j.optString("version")).also {
                encontradas[it.id] = it
                avisar()
            }
        }
    }.getOrNull() ?: if (comMarca) marca(ip) else null

    private fun marca(ip: String): Tv? {
        val (m, nome) = TvReversa.marcaDaTv(ip, rapido) ?: return null
        return Tv("${m.name.lowercase()}-$ip", nome, ip, marca = m).also { encontradas[it.id] = it; avisar() }
    }

    @Suppress("DEPRECATION")
    fun ipDoCelular(): String? = runCatching {
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val n = wifi.connectionInfo.ipAddress
        if (n == 0) null else "${n and 0xff}.${n shr 8 and 0xff}.${n shr 16 and 0xff}.${n shr 24 and 0xff}"
    }.getOrNull()

    // ---------- conexão ----------

    fun conectar(alvo: Tv, pin: String? = null) {
        canal?.fechar(); canal = null
        tv = alvo
        querConectado = true
        pinEnviado = pin
        situacao = Situacao.CONECTANDO
        avisar()
        val ola = { enviar(JSONObject().put("t", "hello").put("cid", cid).put("name", nomeDoCelular).apply { pin?.let { put("pin", it) } }); repeat(6) { i -> principal.postDelayed({ ping() }, 150L * i) } }
        if (alvo.marca == TvReversa.Marca.VEGA) {
            // O Fire TV já está ligado na porta (ou vai ligar quando o Saimo abrir nele).
            val pronta = prontasVega[alvo.ip]?.takeIf { it.aberta && !it.fechada }
            if (pronta == null) {
                Log.i("SaimoTV", "connect vega: ${alvo.ip} ainda não ligou (${prontasVega.keys})")
                // Ainda não ligou: espera ele achar o celular (o Saimo do Fire TV procura a cada minuto).
                situacao = Situacao.CONECTANDO
                avisar()
                principal.postDelayed({
                    if (canal == null && querConectado && tv?.ip == alvo.ip) falhar(app.getString(R.string.celular_connect_vega_espera))
                }, 75_000)
                return
            }
            Log.i("SaimoTV", "connect vega: usando a conexão pronta de ${alvo.ip}")
            prontasVega.remove(alvo.ip)
            pronta.aoMensagem = { t -> if (canal === pronta) runCatching { tratar(JSONObject(t), alvo) } }
            pronta.aoFechar = { if (canal === pronta) caiu() }
            canal = pronta
            ola()
            return
        }
        if (alvo.marca != null) {
            val ip = ipDoCelular() ?: return falhar(app.getString(R.string.celular_connect_sem_wifi))
            lateinit var c: TvReversa.Conexao
            c = TvReversa.abrir(app, alvo.ip, alvo.marca, ip) { motivo -> if (canal === c) falhar(app.getString(R.string.celular_connect_lg_samsung_falhou, motivo)) }
            c.aoAbrir = { if (canal === c) ola() }
            c.aoMensagem = { t -> if (canal === c) runCatching { tratar(JSONObject(t), alvo) } }
            c.aoFechar = { if (canal === c) caiu() }
            canal = c
            return
        }
        lateinit var ws: WebSocket
        val fio = object : Canal {
            override fun enviar(texto: String) = ws.send(texto)
            override fun fechar() { ws.close(1000, null) }
        }
        canal = fio
        ws = http.newWebSocket(Request.Builder().url("ws://${alvo.ip}:$PORTA/ws").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { if (canal === fio) ola() }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (canal !== fio) return
                runCatching { tratar(JSONObject(text), alvo) }.onFailure { Log.w("SaimoTV", "connect: mensagem", it) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (canal === fio) caiu() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (canal === fio) caiu() }
        })
    }

    private fun falhar(motivo: String) {
        querConectado = false
        canal = null
        situacao = Situacao.DESCONECTADO
        avisar()
        paraTodos { it.aoFalhar(motivo) }
    }

    fun desconectar() {
        querConectado = false
        canal?.fechar(); canal = null
        situacao = Situacao.DESCONECTADO
        estado = null
        prefs().edit().remove("ultima").apply()
        SomDaTv.parar(app)
        TvReversa.parar()
        esconderNotificacao()
        avisar()
    }

    fun confirmarCodigo(pin: String) = tv?.let { conectar(it, pin) }

    private fun caiu() {
        canal = null
        situacao = Situacao.DESCONECTADO
        esconderNotificacao()
        avisar()
        // Wi-Fi oscilou ou a TV fechou o app: tenta de novo, cada vez mais devagar.
        val alvo = tv ?: return
        if (!querConectado || alvo.marca != null) return
        tentativas++
        principal.postDelayed({ if (querConectado && canal == null) conectar(alvo, pinEnviado) }, (2000L * tentativas).coerceAtMost(20_000))
    }

    private fun tratar(msg: JSONObject, alvo: Tv) {
        when (msg.optString("t")) {
            "welcome" -> {
                tentativas = 0
                situacao = Situacao.CONECTADO
                codigo = null
                val info = msg.optJSONObject("tv")
                val nome = info?.optString("name")?.takeIf { it.isNotBlank() } ?: alvo.nome
                val id = info?.optString("id")?.takeIf { it.isNotBlank() } ?: alvo.id
                val atual = alvo.copy(id = id, nome = nome)
                tv = atual
                prefs().edit().putString("ultima", JSONObject().put("id", id).put("nome", nome).put("ip", alvo.ip)
                    .put("marca", alvo.marca?.name ?: "").toString()).apply()
                when (val e = escolha()) {
                    null -> perguntarSincronia = atual
                    else -> if (e.alguma) mandarDados()
                }
                SomDaTv.aoReconectar(app)
                mostrarNotificacao(nome)
                avisar()
                acaoPendente?.let { a -> acaoPendente = null; principal.postDelayed(a, 400) }
            }
            "pending" -> {
                situacao = Situacao.PEDINDO_CODIGO
                val pin = msg.optString("pin").takeIf { it.isNotBlank() }
                codigo = pin
                // A TV mandou o código: confirma sozinho, como o app antigo.
                if (pin != null && pinEnviado != pin) { pinEnviado = pin; enviar(JSONObject().put("t", "hello").put("cid", cid).put("name", nomeDoCelular).put("pin", pin)) }
                avisar()
            }
            "denied" -> desconectar()
            "state" -> { estado = msg; avisar() }
            "textRequest" -> paraTodos { it.aoPedirTexto(msg.optString("hint", "Buscar"), msg.optString("value")) }
            "textDone" -> paraTodos { it.aoTerminarTexto() }
            "episodios" -> msg.optJSONArray("lista")?.let { l -> paraTodos { it.aoChegarEpisodios(msg.optInt("temporada"), l) } }
            "pong" -> if (msg.has("c0")) SomDaTv.registrarPong(SystemClock.elapsedRealtime() - msg.optLong("c0"))
            "pos" -> msg.optJSONArray("screens")?.let { SomDaTv.registrarPosicoes(it) }
            "dados" -> {
                // Sem aceite para esta TV, nada do que ela manda entra no celular.
                val e = escolha() ?: return
                if (!e.alguma) return
                escopo.launch(semDerrubar) { SincroniaConnect.aplicar(app, filtrar(msg, e)) }
            }
        }
    }

    private fun ping() = enviar(JSONObject().put("t", "ping").put("c0", SystemClock.elapsedRealtime()))

    fun enviar(j: JSONObject): Boolean = canal?.enviar(j.toString()) == true

    // ---------- comandos (os mesmos do app antigo) ----------

    fun tecla(codigo: String) = enviar(JSONObject().put("t", "key").put("code", codigo))
    fun volume(delta: Int) = enviar(JSONObject().put("t", "volume").put("delta", delta))
    fun mudo(ligar: Boolean) = enviar(JSONObject().put("t", "volume").put("mute", ligar))
    fun texto(valor: String) = enviar(JSONObject().put("t", "text").put("value", valor))
    fun abrir(tela: String) = enviar(JSONObject().put("t", "abrir").put("tela", tela))
    fun favorito() = enviar(JSONObject().put("t", "favorito"))
    fun anterior() = enviar(JSONObject().put("t", "anterior"))
    fun fonte(delta: Int) = enviar(JSONObject().put("t", "fonte").put("delta", delta))
    fun escolherFonte(indice: Int) = enviar(JSONObject().put("t", "fonte").put("indice", indice))
    fun escolherFaixa(tipo: String, indice: Int) = enviar(JSONObject().put("t", "faixa").put("tipo", tipo).put("indice", indice))
    fun timer(min: Int) = enviar(JSONObject().put("t", "timer").put("min", min))
    fun brilho(valor: Int) = enviar(JSONObject().put("t", "brilho").put("valor", valor.coerceIn(0, 100)))
    fun pausar() = enviar(JSONObject().put("t", "playPause"))
    fun pular(deltaMs: Long) = enviar(JSONObject().put("t", "seek").put("delta", deltaMs))
    fun irPara(ms: Long) = enviar(JSONObject().put("t", "seek").put("ms", ms.coerceAtLeast(0)))
    fun pedirEpisodios(temporada: Int) = enviar(JSONObject().put("t", "episodios").put("temporada", temporada))
    fun escolherEpisodio(temporada: Int, episodio: Int) = enviar(JSONObject().put("t", "episodio").put("temporada", temporada).put("episodio", episodio))
    fun multiTela(ligar: Boolean) = enviar(JSONObject().put("t", "multi").put("on", ligar))
    fun telaAtiva(idx: Int) = enviar(JSONObject().put("t", "activeScreen").put("idx", idx))
    fun somDaTv(src: String) = enviar(JSONObject().put("t", "tvAudio").put("src", src))
    fun somNoCelular(src: String) = enviar(JSONObject().put("t", "phoneAudio").put("src", src))
    fun pedirSincronia() = enviar(JSONObject().put("t", "sync"))
    fun sintonizar(canal: String, tela: Int? = null) = enviar(JSONObject().put("t", "tune").put("channel", canal).apply { tela?.let { put("screen", it) } })

    /** Abre um filme ou episódio na TV (ela procura no acervo dela pelo nome). */
    fun tocarNaTv(titulo: String, serie: Boolean, letra: String, ano: String, temporada: Int = 0, episodio: Int = 0, capa: String? = null, inicioMs: Long = 0) =
        enviar(JSONObject().put("t", "playVod").put("key", titulo).put("title", titulo).put("isSeries", serie)
            .put("letter", letra).put("year", ano).apply {
                if (temporada > 0) { put("temporada", temporada); put("episodio", episodio) }
                capa?.let { put("poster", it) }
                if (inicioMs > 0) put("startTime", inicioMs / 1000)
            })

    /** Manda os addons (e o Debrid, se ele permitir) para a TV agora (POST /addons). */
    suspend fun enviarAddons(): Boolean = withContext(Dispatchers.IO) {
        val ip = tv?.ip ?: return@withContext false
        val corpo = JSONObject().put("addons", AddonsStore.exportarJsonArray()).apply {
            if (DebridStore.sincronizarConnectAtivo()) put("debrid", DebridStore.exportarJson(true))
        }
        runCatching {
            http.newCall(Request.Builder().url("http://$ip:$PORTA/addons")
                .post(corpo.toString().toRequestBody("application/json".toMediaType())).build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    // ---------- dados com esta TV ----------

    /** Nulo: ainda não perguntou para esta TV. */
    fun escolha(id: String? = tv?.id): Escolha? {
        id ?: return null
        val bruto = prefs().all["sinc:$id"] ?: return null
        // Versão anterior guardava só sim/não.
        if (bruto is Boolean) return if (bruto) Escolha.TUDO else Escolha.NADA
        val j = (bruto as? String)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return Escolha.NADA
        return Escolha(j.optBoolean("favoritos"), j.optBoolean("listas"), j.optBoolean("addons"), j.optBoolean("historico"))
    }

    fun definirEscolha(id: String, e: Escolha) {
        prefs().edit().putString("sinc:$id", JSONObject().put("favoritos", e.favoritos).put("listas", e.listas)
            .put("addons", e.addons).put("historico", e.historico).toString()).apply()
        if (perguntarSincronia?.id == id) perguntarSincronia = null
        if (e.alguma) mandarDados()
        avisar()
    }

    fun dispensarPergunta() { perguntarSincronia = null; avisar() }

    private val mandarDepois = Runnable { mandarDados() }

    fun mandarDados() {
        val e = escolha() ?: return
        if (!e.alguma) return
        escopo.launch(semDerrubar) {
            runCatching {
                val pacote = SincroniaConnect.pacote(app)
                SincroniaConnect.anexarAddonsEDebrid(pacote, AddonsStore.exportarJsonArray(),
                    DebridStore.sincronizarConnectAtivo(), if (DebridStore.sincronizarConnectAtivo()) DebridStore.exportarJson(true) else null)
                val ok = enviar(filtrar(pacote, e).put("t", "dados"))
                Log.i("SaimoTV", "connect: dados enviados=$ok")
            }.onFailure { Log.w("SaimoTV", "connect: pacote de dados", it) }
        }
    }

    /** Só o que a pessoa aceitou com esta TV (vale para o que vai e o que chega). */
    private fun filtrar(p: JSONObject, e: Escolha): JSONObject {
        val j = JSONObject(p.toString())
        if (!e.historico) { j.remove("progresso") }
        if (!e.favoritos) { j.remove("favTitulos"); j.remove("favCanais") }
        if (!e.listas) j.remove("listas")
        if (!e.addons) { j.remove("addons"); j.remove("debrid") }
        if (!e.historico && !e.favoritos) { j.remove("perfis"); j.remove("perfisRemovidos") }
        else j.optJSONArray("perfis")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { pf ->
                if (!e.historico) { pf.remove("progresso"); pf.remove("progressoRemovido") }
                if (!e.favoritos) listOf("favTitulos", "favCanais", "favTitulosRemovidos", "favCanaisRemovidos", "favCanaisEm").forEach { pf.remove(it) }
            }
        }
        return j
    }

    // ---------- estado da TV ----------

    val conectado: Boolean get() = situacao == Situacao.CONECTADO

    /** As telas da TV (uma, ou duas na multi tela), do último `state`. */
    fun telas(): List<JSONObject> {
        val arr = estado?.optJSONArray("screens") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun telaAtual(): JSONObject? = telas().firstOrNull { it.optInt("idx") == (estado?.optInt("active") ?: 0) } ?: telas().firstOrNull()

    // ---------- notificação "Conectado" ----------

    private fun mostrarNotificacao(nome: String) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL_NOTIF) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL_NOTIF, "Saimo Connect", NotificationManager.IMPORTANCE_LOW))
        }
        val abrir = PendingIntent.getActivity(app, 0, Intent(app, RemotoActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify(ID_NOTIF, NotificationCompat.Builder(app, CANAL_NOTIF)
                .setSmallIcon(R.drawable.ic_cast)
                .setContentTitle(app.getString(R.string.celular_connect_notif, nome))
                .setContentText(app.getString(R.string.celular_connect_notif_texto))
                .setContentIntent(abrir).setOngoing(true).setSilent(true).build())
        }
    }

    private fun esconderNotificacao() { runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(ID_NOTIF) } }
}
