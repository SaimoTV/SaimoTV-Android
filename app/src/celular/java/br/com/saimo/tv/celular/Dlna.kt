package br.com.saimo.tv.celular

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Transmitir por DLNA/UPnP para TVs e aparelhos da rede (Samsung, LG, Sony,
 * Philips, TCL, Xbox, Kodi...), sem biblioteca: SSDP acha quem tem o serviço
 * AVTransport, a descrição XML dá o nome e o endereço de controle, e dois
 * pedidos SOAP (SetAVTransportURI + Play) põem o vídeo para tocar. A TV busca
 * o vídeo direto da fonte; o celular não fica no meio.
 *
 * Mesmo protocolo no Mac (`Dlna.swift`) e no Windows (`dlna.rs`).
 * Tudo aqui bloqueia: chamar fora da thread principal.
 */
internal object Dlna {

    data class Aparelho(val id: String, val nome: String, val modelo: String, val controle: String) {
        val rotulo: String get() = if (modelo.isBlank()) nome else "$nome · $modelo"
    }

    @Volatile var conectado: Aparelho? = null
        private set

    /** Os aparelhos que responderam ao M-SEARCH, já com a descrição lida. */
    fun procurar(segundos: Int = 3): List<Aparelho> {
        val locais = ssdp(segundos)
        return locais.mapNotNull { runCatching { descrever(it) }.getOrNull() }
            .distinctBy { it.controle }
            .sortedBy { it.nome.lowercase() }
    }

    private fun ssdp(segundos: Int): Set<String> {
        val locais = LinkedHashSet<String>()
        DatagramSocket().use { s ->
            s.soTimeout = 300
            val grupo = InetAddress.getByName("239.255.255.250")
            val alvos = listOf("urn:schemas-upnp-org:service:AVTransport:1", "urn:schemas-upnp-org:device:MediaRenderer:1")
            repeat(2) {
                for (st in alvos) {
                    val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n".toByteArray()
                    runCatching { s.send(DatagramPacket(msg, msg.size, grupo, 1900)) }
                }
            }
            val fim = System.currentTimeMillis() + segundos * 1000L
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < fim) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue } catch (_: Exception) { break }
                String(p.data, 0, p.length).split("\r\n").forEach { linha ->
                    val i = linha.indexOf(':')
                    if (i > 0 && linha.substring(0, i).trim().equals("location", true)) locais += linha.substring(i + 1).trim()
                }
            }
        }
        return locais
    }

    private fun tag(nome: String, texto: String): String? {
        val a = texto.indexOf("<$nome>").takeIf { it >= 0 } ?: return null
        val b = texto.indexOf("</$nome>", a).takeIf { it >= 0 } ?: return null
        return texto.substring(a + nome.length + 2, b).trim()
    }

    private fun descrever(local: String): Aparelho? {
        // TVs antigas (Samsung 2015) às vezes respondem 200 com o corpo vazio: tenta de novo.
        var xml = ""
        for (t in 0 until 3) {
            if (xml.contains("<service>")) break
            if (t > 0) Thread.sleep(400)
            xml = runCatching { ler(local) }.getOrDefault("")
        }
        var controle: String? = null
        var resto = xml
        while (true) {
            val a = resto.indexOf("<service>").takeIf { it >= 0 } ?: break
            val b = resto.indexOf("</service>", a).takeIf { it >= 0 } ?: break
            val bloco = resto.substring(a, b)
            if (bloco.contains("AVTransport")) { controle = tag("controlURL", bloco); break }
            resto = resto.substring(b + 10)
        }
        controle ?: return null
        val base = tag("URLBase", xml)?.takeIf { it.startsWith("http") } ?: local
        val url = URL(URL(base), controle).toString()
        val nome = tag("friendlyName", xml)?.let(::desfazer) ?: URL(local).host
        val modelo = tag("modelName", xml)?.let(::desfazer).orEmpty()
        return Aparelho(local, nome, if (modelo == nome) "" else modelo, url)
    }

    private fun ler(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000
        c.setRequestProperty("User-Agent", "Saimo TV")
        return try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    /** Manda o vídeo e dá Play. `true` se a TV aceitou. */
    fun tocar(a: Aparelho, url: String, titulo: String): Boolean {
        // Algumas TVs recusam vídeo novo com outro tocando: Stop antes (erro ignorado).
        acao(a.controle, "Stop", "<InstanceID>0</InstanceID>")
        val meta = didl(titulo, url)
        val ok = acao(a.controle, "SetAVTransportURI",
            "<InstanceID>0</InstanceID><CurrentURI>${xml(url)}</CurrentURI><CurrentURIMetaData>${xml(meta)}</CurrentURIMetaData>") &&
            acao(a.controle, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
        conectado = if (ok) a else conectado
        return ok
    }

    fun parar() {
        val a = conectado ?: return
        conectado = null
        acao(a.controle, "Stop", "<InstanceID>0</InstanceID>")
    }

    private fun acao(controle: String, nome: String, corpo: String): Boolean = runCatching {
        val envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$nome xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
            "$corpo</u:$nome></s:Body></s:Envelope>"
        val c = URL(controle).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 8000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        c.setRequestProperty("SOAPAction", "\"urn:schemas-upnp-org:service:AVTransport:1#$nome\"")
        try {
            c.outputStream.use { it.write(envelope.toByteArray()) }
            c.responseCode in 200..299
        } finally { c.disconnect() }
    }.getOrDefault(false)

    /** Metadados DIDL-Lite: várias TVs (Samsung, LG) só tocam com eles e com o tipo certo. */
    internal fun didl(titulo: String, url: String): String {
        val caminho = url.substringBefore('?').lowercase()
        val tipo = when {
            url.contains("m3u8") -> "application/vnd.apple.mpegurl"
            caminho.endsWith(".ts") || caminho.contains("/live/") -> "video/mp2t"
            caminho.endsWith(".mkv") -> "video/x-matroska"
            caminho.endsWith(".avi") -> "video/x-msvideo"
            else -> "video/mp4"
        }
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${xml(titulo)}</dc:title>" +
            "<upnp:class>object.item.videoItem</upnp:class><res protocolInfo=\"http-get:*:$tipo:*\">${xml(url)}</res></item></DIDL-Lite>"
    }

    internal fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun desfazer(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&")
}
