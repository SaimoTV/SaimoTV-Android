package br.com.saimo.tv.celular

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.Favorites
import br.com.saimo.tv.FontesDesativadas
import br.com.saimo.tv.MinhasListas
import br.com.saimo.tv.R
import br.com.saimo.tv.VodFavoritos

/**
 * Favoritos do perfil: canais (tocar abre o canal) e títulos (abre a ficha),
 * em fileiras: canais, filmes e séries.
 */
@UnstableApi
internal class AbaFavoritos(private val tela: AppCompatActivity) {

    private val fileiras = FileirasAdapter(tela.lifecycleScope) { tela.abrirFicha(it.alvo) }
    private lateinit var vazio: View

    val vista: View by lazy { montarVista() }

    fun aoAbrir() {
        val lista = mutableListOf<Fileira>()
        val canais = FontesDesativadas.peneirarCanais(Categorias.ordenar(MinhasListas.canaisDaTela())).filter { Favorites.contains(it.name) }
        if (canais.isNotEmpty()) {
            lista += Fileira(tela.getString(R.string.celular_canais_favoritos), canais.mapIndexed { i, canal ->
                Poster(br.com.saimo.tv.Alvo(canal.name, false, ""), canal.logo.orEmpty(), aoTocar = {
                    CanaisNoAr.lista = canais
                    tela.startActivity(Intent(tela, CelularPlayerActivity::class.java).putExtra(CelularPlayerActivity.EXTRA_INDICE, i))
                })
            })
        }
        val titulos = VodFavoritos.lista(tela)
        val filmes = titulos.filter { !it.serie }
        val series = titulos.filter { it.serie }
        if (filmes.isNotEmpty()) lista += Fileira(tela.getString(R.string.vod_filmes), filmes.map {
            Poster(br.com.saimo.tv.Alvo(it.titulo, false, it.letra, it.ano), "", detalhe = it.ano.ifBlank { null })
        })
        if (series.isNotEmpty()) lista += Fileira(tela.getString(R.string.vod_series), series.map {
            Poster(br.com.saimo.tv.Alvo(it.titulo, true, it.letra, it.ano), "", detalhe = it.ano.ifBlank { null })
        })
        fileiras.mostrar(lista)
        vazio.visibility = if (lista.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun montarVista(): View {
        val c = tela
        val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(Ui.texto(c, 26f, negrito = true).apply {
            text = c.getString(R.string.celular_favoritos)
            setPadding(Ui.dp(c, 20f), Ui.dp(c, 14f), Ui.dp(c, 20f), Ui.dp(c, 4f))
        })
        val miolo = FrameLayout(c)
        miolo.addView(RecyclerView(c).apply {
            layoutManager = LinearLayoutManager(c)
            adapter = fileiras
        })
        vazio = Ui.texto(c, 15f, Ui.SECUNDARIO).apply {
            text = c.getString(R.string.celular_favoritos_vazio)
            gravity = Gravity.CENTER
            setPadding(Ui.dp(c, 32f), 0, Ui.dp(c, 32f), 0)
            visibility = View.GONE
        }
        miolo.addView(vazio, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        raiz.addView(miolo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return raiz
    }
}
