package br.com.saimo.tv

import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** O formato das listas cifradas, sem nada de Android (SaimoCatalogos/docs/listas-cifradas.md). */
object CofreFormato {

    class Chaves(val dados: ByteArray, val nomes: ByteArray)

    private val ENVELOPE = "SXK1".toByteArray()
    private val ARQUIVO = byteArrayOf('S'.code.toByte(), 'X'.code.toByte(), '1'.code.toByte(), 0)
    private const val ENTRADA = 4 + 12 + 64 + 16

    fun comeca(bytes: ByteArray, marca: ByteArray) =
        bytes.size >= marca.size && marca.indices.all { bytes[it] == marca[it] }

    fun ehCifrado(bytes: ByteArray) = comeca(bytes, ARQUIVO)

    /** O envelope `c/k`: as chaves das listas, se houver uma entrada deste app. */
    fun abrirEnvelope(bytes: ByteArray, id: String, chaveDoApp: ByteArray): Chaves? {
        if (!comeca(bytes, ENVELOPE) || bytes.size < 5) return null
        for (i in 0 until (bytes[4].toInt() and 255)) {
            val de = 5 + i * ENTRADA
            if (de + ENTRADA > bytes.size) return null
            if (String(bytes, de, 4, Charsets.US_ASCII) != id) continue
            val carga = runCatching {
                abrir(chaveDoApp, bytes, de + 4, de + ENTRADA, "SXK1$id".toByteArray())
            }.getOrNull() ?: return null
            return Chaves(carga.copyOfRange(0, 32), carga.copyOfRange(32, 64))
        }
        return null
    }

    /** Nome do arquivo em `c/` para o caminho da lista (ex.: `catalogo.txt`). */
    fun nomeOpaco(chaves: Chaves, caminho: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(chaves.nomes, "HmacSHA256"))
        return mac.doFinal(caminho.toByteArray()).take(16).joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    /** Abre um arquivo de `c/`. Falha (exceção) se foi alterado ou trocado por outro. */
    fun abrirArquivo(chaves: Chaves, caminho: String, bytes: ByteArray): ByteArray {
        require(ehCifrado(bytes)) { "arquivo sem a marca" }
        val gz = abrir(chaves.dados, bytes, ARQUIVO.size, bytes.size, caminho.toByteArray())
        return GZIPInputStream(gz.inputStream()).use { it.readBytes() }
    }

    /** nonce (12) + texto cifrado + etiqueta, entre [de] e [ate]. */
    fun abrir(chave: ByteArray, bytes: ByteArray, de: Int, ate: Int, aad: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(chave, "AES"), GCMParameterSpec(128, bytes, de, 12))
        c.updateAAD(aad)
        return c.doFinal(bytes, de + 12, ate - de - 12)
    }
}
