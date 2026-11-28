package br.com.saimo.tv.celular

import android.content.Context
import android.content.Intent
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.FontesDesativadas
import br.com.saimo.tv.MinhasListas
import br.com.saimo.tv.Rotas

/**
 * As rotas do celular: telas comuns (busca, rádios, guia, ator, links…) que
 * pedem a ficha ou um canal caem na ficha e no player de celular. Carregado
 * pelo Rotas.iniciar() quando o app abre.
 */
@UnstableApi
object RotasDoCelular {
    init {
        Rotas.ficha = { c, alvo ->
            c.startActivity(alvo.em(Intent(c, CelularFichaActivity::class.java)).apply { if (c !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }
        Rotas.canal = { c, nome -> abrirCanal(c, nome) }
        Rotas.conta = { c -> CelularContaActivity.abrir(c) }
        Rotas.radio = { c, nome, url -> CelularRadioActivity.abrir(c, nome, url) }
    }

    fun abrirCanal(c: Context, nome: String?) {
        val canais = FontesDesativadas.peneirarCanais(Categorias.ordenar(MinhasListas.canaisDaTela()))
        val i = nome?.let { n -> canais.indexOfFirst { it.name == n }.takeIf { it >= 0 } ?: canais.indexOfFirst { it.name.equals(n, true) } } ?: -1
        val intent = if (i >= 0) {
            CanaisNoAr.lista = canais
            Intent(c, CelularPlayerActivity::class.java).putExtra(CelularPlayerActivity.EXTRA_INDICE, i)
        } else Intent(c, CelularActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (c !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(intent)
    }
}
