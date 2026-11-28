package br.com.saimo.tv.celular

import android.content.Context
import br.com.saimo.tv.Enderecos
import br.com.saimo.tv.Radios
import br.com.saimo.tv.Remote
import kotlinx.coroutines.runBlocking

/** Dados para os testes do carro: os endereços do Saimo e as listas baixadas (sem depender do estado do emulador). */
internal object Preparo {
    fun tudo(ctx: Context) = runBlocking {
        Enderecos.iniciar(ctx)
        if (Enderecos.canais == null) Enderecos.definir(ctx, "https://canais-saimo.pages.dev/", "https://filmes-saimo.pages.dev/")
        Remote.refresh(ctx, forcar = true)
        Remote.loadCached(ctx)
        runCatching { Radios.baixar(ctx) }
    }
}
