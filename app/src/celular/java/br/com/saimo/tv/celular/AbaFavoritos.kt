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
import kotlinx.coroutines.launch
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
        fileiraCanais = null
        val canais = CanaisDaPessoa.peneirar(tela, FontesDesativadas.peneirarCanais(Categorias.ordenar(MinhasListas.canaisDaTela()))).filter { Favorites.contains(it.name) }
        if (canais.isNotEmpty()) {
            lista += Fileira(tela.getString(R.string.celular_canais_favoritos), canais.mapIndexed { i, canal ->
                Poster(br.com.saimo.tv.Alvo(canal.name, false, ""), canal.logo.orEmpty(), logo = true, aoTocar = {
                    CanaisDaPessoa.abrir(tela, canal.name) {
                        CanaisNoAr.lista = canais
                        tela.startActivity(Intent(tela, CelularPlayerActivity::class.java).putExtra(CelularPlayerActivity.EXTRA_INDICE, i))
                    }
                })
            }).also { fileiraCanais = it }
        }
        val titulos = casarComOAcervo(VodFavoritos.lista(tela))
        val filmes = titulos.filter { !it.alvo.serie }
        val series = titulos.filter { it.alvo.serie }
        if (filmes.isNotEmpty()) lista += Fileira(tela.getString(R.string.vod_filmes), filmes)
        if (series.isNotEmpty()) lista += Fileira(tela.getString(R.string.vod_series), series)
        fileiras.mostrar(lista)
        vazio.visibility = if (lista.isEmpty()) View.VISIBLE else View.GONE
    }

    private var fileiraCanais: Fileira? = null
    private var tarefa: kotlinx.coroutines.Job? = null

    /**
     * Cada favorito casa com o título do acervo (nome sem ano, tipo, letra): favorito vindo
     * de outro aparelho pode ter o tipo ou a letra trocados, e aí a ficha ficava sem episódios.
     */
    private fun casarComOAcervo(favs: List<VodFavoritos.Item>): List<Poster> {
        val inicial = favs.map { f -> poster(f.titulo, f.serie, f.letra, f.ano) }
        tarefa?.cancel()
        tarefa = tela.lifecycleScope.launch(br.com.saimo.tv.semDerrubar) {
            val todas = br.com.saimo.tv.Vod.entradas(tela)
            val porNome = todas.groupBy { br.com.saimo.tv.Vod.normalizar(br.com.saimo.tv.Generos.semAno(it.titulo)) }
            val acertados = favs.map { f ->
                val candidatos = porNome[br.com.saimo.tv.Vod.normalizar(br.com.saimo.tv.Generos.semAno(f.titulo))].orEmpty()
                val anoDoFav = f.ano.ifBlank { Regex("\\((\\d{4})\\)\\s*$").find(f.titulo)?.groupValues?.get(1).orEmpty() }
                val mesmo = candidatos.filter { it.serie == f.serie }
                // Só troca pelo título do acervo quando é inequívoco (nome inteiro ou ano iguais);
                // senão duas séries de mesmo nome (refilmagens) viravam a mesma e uma sumia.
                val melhor = mesmo.firstOrNull { br.com.saimo.tv.Vod.normalizar(it.achado.titulo) == br.com.saimo.tv.Vod.normalizar(f.titulo) }
                    ?: mesmo.firstOrNull { anoDoFav.isNotBlank() && it.achado.ano == anoDoFav }
                    ?: mesmo.singleOrNull()
                if (melhor != null) poster(melhor.achado.titulo, melhor.serie, melhor.achado.letra, melhor.achado.ano)
                else poster(f.titulo, f.serie, f.letra, f.ano)
            }.distinctBy { it.alvo.serie to it.alvo.titulo to it.alvo.ano }
            val l = mutableListOf<Fileira>()
            fileiraCanais?.let { l += it }
            val f = acertados.filter { !it.alvo.serie }; val s = acertados.filter { it.alvo.serie }
            if (f.isNotEmpty()) l += Fileira(tela.getString(R.string.vod_filmes), f)
            if (s.isNotEmpty()) l += Fileira(tela.getString(R.string.vod_series), s)
            fileiras.mostrar(l)
        }
        return inicial
    }

    /**
     * A capa vem do acervo pelo nome com o ano ("Duna (2021)"): pelo nome sem ano, dois filmes
     * de mesmo nome trocam de capa. Só sem o ano casa o nome puro.
     */
    private fun poster(titulo: String, serie: Boolean, letra: String, ano: String): Poster {
        val completo = if (ano.isBlank()) titulo else "$titulo ($ano)"
        val capa = listOf(completo, titulo, br.com.saimo.tv.Generos.semAno(titulo))
            .firstNotNullOfOrNull { br.com.saimo.tv.Generos.capa(it, serie) }.orEmpty()
        return Poster(br.com.saimo.tv.Alvo(titulo, serie, letra, ano), capa, detalhe = ano.ifBlank { null })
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
