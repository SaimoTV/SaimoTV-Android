package br.com.saimo.tv

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class RetomadorTest {
    private val arquivo = ByteArray(10_000) { (it % 251).toByte() }

    /** Cada conexão entrega no máximo [porConexao] bytes e cai; as [recusas] seguintes dão 502. */
    private inner class Servidor(
        val porConexao: Int,
        val recusas: Int = 0,
        val comErro: Boolean = false,
        val informaTamanho: Boolean = true,
    ) : Retomador.Origem {
        var posicao = 0
        var servidos = 0
        var aRecusar = 0
        var conexoes = 0
        override fun abrir(posicao: Long): Long {
            if (aRecusar > 0) { aRecusar--; throw IOException("502") }
            this.posicao = posicao.toInt()
            servidos = 0
            conexoes++
            return if (informaTamanho) arquivo.size - posicao else -1
        }
        override fun ler(destino: ByteArray, inicio: Int, tamanho: Int): Int {
            if (posicao >= arquivo.size) return -1
            if (servidos >= porConexao) {
                aRecusar = recusas
                if (comErro) throw IOException("unexpected end of stream")
                return -1
            }
            val n = minOf(tamanho, porConexao - servidos, arquivo.size - posicao)
            arquivo.copyInto(destino, inicio, posicao, posicao + n)
            posicao += n
            servidos += n
            return n
        }
        override fun fechar() {}
    }

    private fun lerTudo(r: Retomador): ByteArray {
        val saida = ByteArrayOutputStream()
        val b = ByteArray(700)
        while (true) {
            val n = r.ler(b, 0, b.size)
            if (n < 0) return saida.toByteArray()
            saida.write(b, 0, n)
        }
    }

    private fun ler(s: Servidor): ByteArray {
        val r = Retomador(s) {}
        r.abrir(0)
        return lerTudo(r)
    }

    @Test fun conexaoQueCaiSemAvisoEntregaArquivoInteiro() =
        assertArrayEquals(arquivo, ler(Servidor(porConexao = 1_500)))

    @Test fun conexaoQueCaiComErroERecusaReconexaoEntregaArquivoInteiro() =
        assertArrayEquals(arquivo, ler(Servidor(porConexao = 3_000, recusas = 3, comErro = true)))

    @Test fun fonteQueNaoVoltaDesiste() {
        val s = Servidor(porConexao = 1_000, recusas = 100)
        assertThrows(IOException::class.java) { ler(s) }
    }

    @Test fun semTamanhoNaoReconecta() {
        val s = Servidor(porConexao = 1_000, informaTamanho = false)
        assertEquals(1_000, ler(s).size)
        assertEquals(1, s.conexoes)
    }
}
