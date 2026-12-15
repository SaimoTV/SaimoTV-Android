package br.com.saimo.tv

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A chave deste app, montada em código nativo (src/main/cpp/cofre.c). */
internal object Chave {
    init { System.loadLibrary("saimocofre") }
    external fun bytes(): ByteArray
    external fun id(): String
}

/**
 * Listas cifradas e cópia no aparelho.
 *
 * Um endereço de listas que publica `c/k` é lido cifrado: o [interceptor] troca
 * o pedido de `base + arquivo` pelo arquivo opaco em `base + c/`, abre e entrega
 * o texto a quem pediu, que não precisa saber de nada. Endereço sem `c/k` (lista
 * de terceiro) segue como sempre.
 *
 * O que vai para o disco passa por [gravar]: a lista nunca fica em claro no
 * armazenamento.
 */
object Cofre {

    private class Base(val chaves: CofreFormato.Chaves?)

    private val bases = ConcurrentHashMap<String, Base>()
    private val candidatas = ConcurrentHashMap.newKeySet<String>()

    /** Um endereço ainda não escolhido que vai ser testado. */
    fun candidata(base: String) { candidatas.add(base) }

    /** O endereço de listas do pedido, escrito como o OkHttp escreve (o digitado pode ter maiúscula). */
    private fun baseDe(url: String): HttpUrl? =
        (listOfNotNull(Enderecos.canais, Enderecos.filmes) + candidatas).asSequence()
            .mapNotNull { it.toHttpUrlOrNull() }
            .firstOrNull { url.startsWith(it.toString()) }

    val interceptor = Interceptor { chain ->
        val pedido = chain.request()
        val url = pedido.url.toString()
        val baseUrl = baseDe(url) ?: return@Interceptor chain.proceed(pedido)
        val base = baseUrl.toString()
        // Caminho já decodificado (filmes-%23.txt é o arquivo "filmes-#.txt").
        val antes = baseUrl.pathSegments.count { it.isNotEmpty() }
        val caminho = pedido.url.pathSegments.drop(antes).joinToString("/")
        if (caminho.isEmpty() || caminho == "versao.json" || caminho == "apoiadores.txt" || caminho.startsWith("c/")) {
            return@Interceptor chain.proceed(pedido)
        }
        val chaves = chavesDe(chain, base) ?: return@Interceptor chain.proceed(pedido)
        val resposta = chain.proceed(
            pedido.newBuilder().url(base + "c/" + CofreFormato.nomeOpaco(chaves, caminho)).build())
        if (resposta.code != 200) return@Interceptor resposta
        abrir(resposta, chaves, caminho)
    }

    private fun abrir(resposta: Response, chaves: CofreFormato.Chaves, caminho: String): Response {
        val claro = try {
            CofreFormato.abrirArquivo(chaves, caminho, resposta.body.bytes())
        } catch (e: Exception) {
            resposta.close()
            throw IOException("lista cifrada inválida: $caminho", e)
        }
        val tipo = if (caminho.endsWith(".json")) "application/json" else "text/plain"
        return resposta.newBuilder()
            .removeHeader("Content-Length")
            .removeHeader("Content-Encoding")
            .body(claro.toResponseBody("$tipo; charset=utf-8".toMediaType()))
            .build()
    }

    /** As chaves de um endereço, pelo `c/k` dele; guarda a resposta até o app fechar. */
    private fun chavesDe(chain: Interceptor.Chain, base: String): CofreFormato.Chaves? {
        bases[base]?.let { return it.chaves }
        val envelope = Request.Builder().url(base + "c/k").header("Cache-Control", "no-cache")
            .header("User-Agent", Playback.DEFAULT_USER_AGENT).build()
        chain.proceed(envelope).use { r ->
            // Erro do servidor não decide nada: pergunta de novo no próximo pedido.
            if (r.code >= 500) return null
            val chaves = if (r.code == 200) CofreFormato.abrirEnvelope(r.body.bytes(), Chave.id(), Chave.bytes()) else null
            bases[base] = Base(chaves)
            return chaves
        }
    }

    // MARK: - Disco

    private val MARCA = byteArrayOf('S'.code.toByte(), 'X'.code.toByte(), 'D'.code.toByte(), 0)

    private val chaveDoDisco: SecretKeySpec by lazy {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(Chave.bytes(), "HmacSHA256"))
        SecretKeySpec(mac.doFinal("disco".toByteArray()), "AES")
    }

    fun gravar(arquivo: File, texto: String) = gravar(arquivo, texto.toByteArray())

    fun gravar(arquivo: File, claro: ByteArray) {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, chaveDoDisco, GCMParameterSpec(128, nonce))
        // Temporário e troca: um desligamento no meio não deixa arquivo pela metade.
        val novo = File(arquivo.path + ".novo")
        novo.outputStream().use { saida ->
            saida.write(MARCA)
            saida.write(nonce)
            saida.write(c.doFinal(claro))
        }
        if (!novo.renameTo(arquivo)) throw IOException("não gravou ${arquivo.name}")
    }

    /**
     * Lê o que [gravar] guardou; arquivo antigo, em claro, é lido como está.
     * Cópia que não abre (versão nova com outra chave) é apagada junto do ETag,
     * senão o servidor responderia "não mudou" para um arquivo ilegível.
     */
    fun ler(arquivo: File): String {
        val bytes = arquivo.readBytes()
        if (!CofreFormato.comeca(bytes, MARCA)) return String(bytes)
        return try {
            String(CofreFormato.abrir(chaveDoDisco.encoded, bytes, MARCA.size, bytes.size, ByteArray(0)))
        } catch (e: Exception) {
            arquivo.delete()
            File(arquivo.path + ".etag").delete()
            throw IOException("cópia ilegível: ${arquivo.name}", e)
        }
    }
}
