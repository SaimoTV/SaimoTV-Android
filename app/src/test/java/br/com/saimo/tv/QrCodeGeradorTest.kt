package br.com.saimo.tv

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class QrCodeGeradorTest {

    /** Exemplo da norma ("HELLO WORLD", versão 1-M): 16 bytes de dados, 10 de correção. */
    @Test fun correcaoDeErrosBateComANorma() {
        val dados = intArrayOf(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17)
        val ec = QrCodeGerador.calcularEc(dados, QrCodeGerador.gerarPolinomioRs(10), 10)
        assertArrayEquals(intArrayOf(196, 35, 39, 119, 235, 215, 231, 226, 93, 23), ec)
    }

    /** Versão 7 em diante: o alinhamento sobre a linha de tempo também é desenhado. */
    @Test fun alinhamentoNaLinhaDeTempoDaVersao7() {
        val m = QrCodeGerador.gerarMatriz("a".repeat(110))
        assertEquals(45, m.tamanho)
        // Centro (22, 6): módulo escuro no meio, anel claro em volta.
        assertEquals(true, m.ativo(22, 6))
        assertEquals(false, m.ativo(21, 6))
        assertEquals(false, m.ativo(23, 6))
        assertEquals(true, m.ativo(20, 6))
    }
}
