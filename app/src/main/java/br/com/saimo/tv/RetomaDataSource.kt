package br.com.saimo.tv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Filme e série em arquivo: há servidor que fecha a conexão no meio (ou enquanto
 * o buffer está cheio e a leitura parada). Aqui a conexão é reaberta no mesmo
 * byte, por baixo do player: ele segue consumindo o buffer e a imagem não para.
 */
class Retomador(
    private val origem: Origem,
    private val esperar: (Long) -> Unit = { Thread.sleep(it) },
) {
    interface Origem {
        /** Abre a partir de [posicao]; devolve quantos bytes faltam, ou -1 se não sabe. */
        fun abrir(posicao: Long): Long
        /** -1 quando a conexão acabou. */
        fun ler(destino: ByteArray, inicio: Int, tamanho: Int): Int
        fun fechar()
    }

    private var posicao = 0L
    private var fim = -1L
    private var aberto = false
    private var falhas = 0

    fun abrir(inicio: Long): Long {
        posicao = inicio
        falhas = 0
        val resta = origem.abrir(inicio)
        fim = if (resta >= 0) inicio + resta else -1
        aberto = true
        return resta
    }

    fun ler(destino: ByteArray, inicio: Int, tamanho: Int): Int {
        if (tamanho == 0) return 0
        var ultimoErro: IOException? = null
        while (true) {
            if (fim >= 0 && posicao >= fim) return -1
            try {
                if (!aberto) {
                    origem.abrir(posicao)
                    aberto = true
                }
                val n = origem.ler(destino, inicio, tamanho)
                if (n > 0) {
                    posicao += n
                    falhas = 0
                    return n
                }
                // Sem tamanho conhecido não dá para saber se foi corte ou fim.
                if (n < 0 && fim < 0) return -1
                if (n == 0) return 0
                ultimoErro = IOException("a fonte fechou a conexão em $posicao de $fim")
            } catch (e: IOException) {
                if (fim < 0 || Thread.currentThread().isInterrupted) throw e
                ultimoErro = e
            }
            fechar()
            if (falhas >= ESPERAS.size) throw ultimoErro!!
            try {
                esperar(ESPERAS[falhas++])
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
        }
    }

    fun fechar() {
        aberto = false
        runCatching { origem.fechar() }
    }

    companion object {
        // Cerca de 30 s ao todo: o servidor costuma recusar (502) a reconexão imediata.
        private val ESPERAS = longArrayOf(0, 500, 1_000, 2_000, 3_000, 5_000, 8_000, 10_000)
    }
}

class RetomaDataSource(private val upstream: DataSource) : DataSource {
    private var pedido: DataSpec? = null

    private val retomador = Retomador(object : Retomador.Origem {
        override fun abrir(posicao: Long): Long {
            val original = pedido!!
            val tamanho = if (original.length == C.LENGTH_UNSET.toLong()) original.length
                else original.position + original.length - posicao
            return upstream.open(original.buildUpon().setPosition(posicao).setLength(tamanho).build())
        }

        override fun ler(destino: ByteArray, inicio: Int, tamanho: Int): Int =
            upstream.read(destino, inicio, tamanho)

        override fun fechar() = upstream.close()
    })

    override fun open(dataSpec: DataSpec): Long {
        pedido = dataSpec
        return retomador.abrir(dataSpec.position)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = retomador.ler(buffer, offset, length)

    override fun close() {
        pedido = null
        retomador.fechar()
    }

    override fun getUri(): Uri? = upstream.uri ?: pedido?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun addTransferListener(transferListener: TransferListener) =
        upstream.addTransferListener(transferListener)

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = RetomaDataSource(upstream.createDataSource())
    }
}
