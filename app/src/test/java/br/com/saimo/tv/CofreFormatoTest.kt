package br.com.saimo.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Lê arquivos cifrados de verdade pelo SaimoCatalogos/scripts/cifrar_listas.mjs
 * com chaves só de teste (src/test/resources/cofre): os dois lados têm de falar
 * o mesmo formato.
 */
class CofreFormatoTest {
    private fun recurso(nome: String) = javaClass.getResourceAsStream("/cofre/$nome")!!.readBytes()
    private val tvbox = ByteArray(32) { 0x33 }
    private val chaves get() = CofreFormato.abrirEnvelope(recurso("k"), "a001", tvbox)!!
    private val texto = "primeira linha\nsegunda linha com acentos: ção\n"

    private fun ler(caminho: String) =
        String(CofreFormato.abrirArquivo(chaves, caminho, recurso(CofreFormato.nomeOpaco(chaves, caminho))))

    @Test fun abreCadaArquivoPeloCaminho() {
        assertEquals(texto, ler("catalogo.txt"))
        assertEquals(texto, ler("filmes-#.txt"))
    }

    @Test fun cadaAppTemASuaEntrada() {
        assertNotNull(CofreFormato.abrirEnvelope(recurso("k"), "a011", ByteArray(32) { 0x44 }))
        assertNull(CofreFormato.abrirEnvelope(recurso("k"), "a001", ByteArray(32) { 0x44 }))
        assertNull(CofreFormato.abrirEnvelope(recurso("k"), "zzzz", tvbox))
        assertNull(CofreFormato.abrirEnvelope("<html>".toByteArray(), "a001", tvbox))
    }

    @Test fun recusaArquivoAlteradoOuTrocado() {
        val certo = recurso(CofreFormato.nomeOpaco(chaves, "catalogo.txt"))
        val alterado = certo.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertThrows(Exception::class.java) { CofreFormato.abrirArquivo(chaves, "catalogo.txt", alterado) }
        assertThrows(Exception::class.java) { CofreFormato.abrirArquivo(chaves, "canais.txt", certo) }
    }
}
