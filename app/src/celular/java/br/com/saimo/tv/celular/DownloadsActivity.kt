package br.com.saimo.tv.celular

import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.Generos
import br.com.saimo.tv.PlayerActivity
import br.com.saimo.tv.Progresso
import br.com.saimo.tv.R
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * O que foi baixado: tocar sem internet, ver o andamento do que ainda baixa e
 * apagar. Um toque longo (ou o lixo) apaga. É a aba Downloads e também a tela
 * aberta pela ficha ([DownloadsActivity]).
 */
@UnstableApi
internal class AbaDownloads(private val tela: AppCompatActivity, private val comVoltar: Boolean) {

    private lateinit var lista: LinearLayout
    private lateinit var vazio: View
    private lateinit var titulo: TextView
    private lateinit var subtitulo: TextView
    private lateinit var setaVoltar: ImageView
    private var vigia: kotlinx.coroutines.Job? = null
    val vista: View by lazy { montarTela() }

    /** Aba à vista: atualiza o andamento a cada segundo e meio. */
    fun aoAbrir() {
        vigia?.cancel()
        vigia = tela.lifecycleScope.launch(semDerrubar) {
            while (true) { montar(); delay(1500) }
        }
    }

    fun aoSair() { vigia?.cancel() }

    /** A série aberta (título|ano): a lista mostra só os episódios dela. Nula: a lista geral. */
    private var serieAberta: String? = null

    private fun chaveDaSerie(i: Baixados.Item) = "${i.alvo.titulo}|${i.alvo.ano}"

    /** Voltar da série para a lista (o botão voltar do aparelho passa por aqui antes de sair). */
    fun voltar(): Boolean {
        if (serieAberta == null) return false
        serieAberta = null; montar(); return true
    }

    private fun montar() {
        val todos = Baixados.todos(tela).sortedByDescending { it.em }
        vazio.visibility = if (todos.isEmpty()) View.VISIBLE else View.GONE
        lista.removeAllViews()
        titulo.text = tela.getString(R.string.celular_downloads)
        val aberta = serieAberta
        if (!comVoltar) setaVoltar.visibility = if (aberta != null) View.VISIBLE else View.GONE
        if (aberta != null) {
            val eps = todos.filter { it.alvo.serie && chaveDaSerie(it) == aberta }
            if (eps.isEmpty()) { serieAberta = null; montar(); return }
            titulo.text = eps.first().alvo.titulo
            subtitulo.text = resumo(eps)
            // Por temporada, em ordem de episódio.
            for ((temp, doTemp) in eps.groupBy { it.temporada }.toSortedMap()) {
                lista.addView(Ui.texto(tela, 12f, Ui.ACENTO_CLARO, negrito = true).apply {
                    text = tela.getString(R.string.celular_temporada_n, temp).uppercase(); letterSpacing = 0.1f
                    setPadding(Ui.dp(tela, 20f), Ui.dp(tela, 16f), 0, Ui.dp(tela, 2f))
                })
                doTemp.sortedBy { it.episodio }.forEach { lista.addView(linha(it, emSerie = true)) }
            }
            return
        }
        subtitulo.text = tela.getString(R.string.celular_downloads_dica)
        // Filmes avulsos e séries agrupadas, na ordem do que baixou por último.
        val vistas = HashSet<String>()
        for (i in todos) {
            if (!i.alvo.serie) { lista.addView(linha(i, emSerie = false)); continue }
            val k = chaveDaSerie(i)
            if (!vistas.add(k)) continue
            lista.addView(cartaoDaSerie(todos.filter { it.alvo.serie && chaveDaSerie(it) == k }))
        }
    }

    private fun resumo(eps: List<Baixados.Item>): String {
        val baixando = eps.count { Baixados.arquivoPronto(tela, it) == null && Baixados.estado(tela, it)?.falhou != true }
        val prontos = eps.size - baixando
        val partes = mutableListOf<String>()
        if (prontos > 0) partes += tela.resources.getQuantityString(R.plurals.celular_eps_baixados, prontos, prontos)
        if (baixando > 0) partes += tela.resources.getQuantityString(R.plurals.celular_eps_baixando, baixando, baixando)
        return partes.joinToString(" · ")
    }

    /** O cartão da série: a capa, o nome e quantos episódios estão baixados (e quantos baixando). */
    private fun cartaoDaSerie(eps: List<Baixados.Item>): View {
        val c = tela
        val primeiro = eps.first()
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(Ui.CARTAO, 16f, c, Ui.BORDA)
            setPadding(Ui.dp(c, 10f), Ui.dp(c, 10f), Ui.dp(c, 10f), Ui.dp(c, 10f))
            Ui.tocavel(this)
            setOnClickListener { serieAberta = chaveDaSerie(primeiro); montar() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = Ui.dp(c, 16f); marginEnd = Ui.dp(c, 16f); topMargin = Ui.dp(c, 8f)
            }
        }
        card.addView(capaDe(primeiro, 64f, 94f), LinearLayout.LayoutParams(Ui.dp(c, 64f), Ui.dp(c, 94f)))
        val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 14f), 0, Ui.dp(c, 8f), 0) }
        textos.addView(Ui.texto(c, 16f, negrito = true).apply { text = Generos.semAno(primeiro.alvo.titulo); maxLines = 2 })
        textos.addView(Ui.texto(c, 13f, Ui.ACENTO).apply { text = resumo(eps); setPadding(0, Ui.dp(c, 4f), 0, 0) })
        val temps = eps.map { it.temporada }.distinct().size
        textos.addView(Ui.texto(c, 12f, Ui.SECUNDARIO).apply {
            text = c.resources.getQuantityString(R.plurals.celular_temporadas_n, temps, temps); setPadding(0, Ui.dp(c, 2f), 0, 0)
        })
        // Andamento do que ainda baixa, somado.
        val emCurso = eps.mapNotNull { i -> Baixados.estado(c, i)?.takeIf { !it.pronto && !it.falhou } }
        if (emCurso.isNotEmpty()) textos.addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = (emCurso.map { it.fracao }.average() * 1000).toInt()
            progressTintList = Ui.tingir(Ui.ACENTO); progressBackgroundTintList = Ui.tingir(Ui.CARTAO_CLARO)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 5f)).apply { topMargin = Ui.dp(c, 6f) })
        card.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(ImageView(c).apply { setImageResource(R.drawable.ic_chevron_right); imageTintList = Ui.tingir(Ui.SECUNDARIO) },
            LinearLayout.LayoutParams(Ui.dp(c, 22f), Ui.dp(c, 22f)))
        return card
    }

    /** Imagens dos episódios por série e temporada (TMDB), guardadas enquanto a tela vive. */
    private val imagensDosEps = HashMap<String, Map<Int, String?>>()

    private fun imagemDoEpisodio(item: Baixados.Item, pronto: Boolean): View {
        val c = tela
        val caixa = FrameLayout(c).apply { background = Ui.fundo(Ui.CARTAO_FORTE, 10f, c); clipToOutline = true }
        val foto = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        caixa.addView(foto, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        caixa.addView(Ui.texto(c, 13f, if (pronto) Ui.FUNDO else Ui.TEXTO, negrito = true).apply {
            text = c.getString(R.string.celular_ep_curto, item.episodio)
            background = Ui.fundo(if (pronto) Ui.ACENTO else 0xCC0B0E14.toInt(), 6f, c)
            setPadding(Ui.dp(c, 6f), Ui.dp(c, 2f), Ui.dp(c, 6f), Ui.dp(c, 2f))
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = Ui.dp(c, 4f); bottomMargin = Ui.dp(c, 4f)
        })
        val chave = "${chaveDaSerie(item)}|${item.temporada}"
        fun mostrar(mapa: Map<Int, String?>) {
            val url = mapa[item.episodio] ?: item.capa.takeIf { it.isNotBlank() } ?: return
            foto.load(url) { crossfade(true) }
        }
        imagensDosEps[chave]?.let { mostrar(it) } ?: tela.lifecycleScope.launch(semDerrubar) {
            val id = item.alvo.tmdbId.takeIf { it > 0 }
                ?: runCatching { br.com.saimo.tv.Titulos.resolver(c, item.alvo)?.tmdbId }.getOrNull() ?: 0
            val mapa = if (id > 0) br.com.saimo.tv.Detalhes.temporada(id, item.temporada).associate { it.numero to it.imagem } else emptyMap()
            imagensDosEps[chave] = mapa
            mostrar(mapa)
        }
        return caixa
    }

    private fun capaDe(item: Baixados.Item, larg: Float, alt: Float): View {
        val c = tela
        return FrameLayout(c).apply {
            background = Ui.fundo(Ui.CARTAO_FORTE, 10f, c); clipToOutline = true
            addView(Ui.texto(c, 20f, Ui.ACENTO, negrito = true).apply { text = item.alvo.titulo.take(1).uppercase(); gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (item.capa.isNotBlank()) addView(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; load(item.capa) { crossfade(true) } },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    /** Quanto já foi visto (0 a 1), ou nulo se nunca abriu. A chave do progresso usa o nome com ou sem ano. */
    private fun assistido(item: Baixados.Item): Float? {
        val c = tela
        val nomes = listOf(item.alvo.nomeCompleto, item.alvo.titulo).distinct()
        for (n in nomes) {
            val chave = if (item.temporada > 0) Progresso.chaveEpisodio(n, item.temporada, item.episodio) else Progresso.chaveFilme(n)
            Progresso.fracao(c, chave)?.let { return it }
        }
        return null
    }

    private fun linha(item: Baixados.Item, emSerie: Boolean): View {
        val c = tela
        val estado = Baixados.estado(c, item)
        val pronto = Baixados.arquivoPronto(c, item)
        val visto = assistido(item)
        val linha = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(Ui.CARTAO, 16f, c, Ui.BORDA)
            setPadding(Ui.dp(c, 10f), Ui.dp(c, 10f), Ui.dp(c, 6f), Ui.dp(c, 10f))
            Ui.tocavel(this)
            setOnClickListener {
                if (pronto != null) PlayerActivity.abrir(c, item.alvo, item.temporada, item.episodio, directUrl = pronto)
                // Falhou (rede caiu de vez, servidor recusou): tocar tenta de novo de onde parou.
                else if (estado?.falhou == true && item.idDoDownload < 0) { BaixadorRapido.tentarDeNovo(c, item); montar() }
            }
            setOnLongClickListener { apagar(item); true }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = Ui.dp(c, 16f); marginEnd = Ui.dp(c, 16f); topMargin = Ui.dp(c, 8f)
            }
        }
        if (emSerie) {
            // A imagem do episódio (como na ficha), com o número por cima.
            linha.addView(imagemDoEpisodio(item, pronto != null), LinearLayout.LayoutParams(Ui.dp(c, 120f), Ui.dp(c, 68f)))
        } else linha.addView(capaDe(item, 56f, 84f), LinearLayout.LayoutParams(Ui.dp(c, 56f), Ui.dp(c, 84f)))
        val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 12f), 0, Ui.dp(c, 8f), 0) }
        textos.addView(Ui.texto(c, 15f, negrito = true).apply {
            text = if (emSerie) c.getString(R.string.celular_episodio_n, item.episodio) else item.rotulo; maxLines = 2
        })
        val situacao = when {
            pronto != null -> c.getString(R.string.celular_baixado, tamanho(File(item.arquivo).length()))
            estado == null -> c.getString(R.string.celular_download_sumiu)
            estado.falhou -> c.getString(R.string.celular_download_falhou)
            estado.total > 0 -> c.getString(R.string.celular_baixando, (estado.fracao * 100).toInt(), tamanho(estado.total))
            else -> c.getString(R.string.celular_na_fila)
        }
        textos.addView(Ui.texto(c, 13f, if (pronto != null) Ui.ACENTO else Ui.SECUNDARIO).apply { text = situacao; setPadding(0, Ui.dp(c, 3f), 0, 0) })
        if (pronto == null && estado != null && !estado.falhou) textos.addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = (estado.fracao * 1000).toInt()
            isIndeterminate = estado.total <= 0
            progressTintList = Ui.tingir(Ui.ACENTO); progressBackgroundTintList = Ui.tingir(Ui.CARTAO_CLARO)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 6f)).apply { topMargin = Ui.dp(c, 6f) })
        // O quanto já assistiu: barra e porcentagem (ou "visto").
        if (pronto != null) {
            val f = visto ?: 0f
            textos.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 1000; progress = (f * 1000).toInt()
                    progressTintList = Ui.tingir(Ui.ACENTO_CLARO); progressBackgroundTintList = Ui.tingir(Ui.CARTAO_CLARO)
                }, LinearLayout.LayoutParams(0, Ui.dp(c, 4f), 1f))
                addView(Ui.texto(c, 11f, Ui.SECUNDARIO).apply {
                    text = when { visto == null -> c.getString(R.string.celular_nao_assistido); f >= 0.95f -> c.getString(R.string.celular_visto); else -> c.getString(R.string.celular_assistido_pct, (f * 100).toInt()) }
                    setPadding(Ui.dp(c, 8f), 0, 0, 0)
                })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(c, 6f) })
        }
        linha.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (pronto != null) linha.addView(ImageView(c).apply {
            setImageResource(R.drawable.ic_play); imageTintList = Ui.tingir(Ui.ACENTO)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
        }, LinearLayout.LayoutParams(Ui.dp(c, 44f), Ui.dp(c, 44f)))
        linha.addView(ImageView(c).apply {
            setImageResource(R.drawable.ic_delete); imageTintList = Ui.tingir(Ui.SECUNDARIO)
            contentDescription = c.getString(R.string.celular_apagar)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
            Ui.tocavel(this); setOnClickListener { apagar(item) }
        }, LinearLayout.LayoutParams(Ui.dp(c, 44f), Ui.dp(c, 44f)))
        return linha
    }

    private fun apagar(item: Baixados.Item) {
        AlertDialog.Builder(tela, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.celular_apagar_titulo)
            .setMessage(tela.getString(R.string.celular_apagar_texto, item.rotulo))
            .setPositiveButton(R.string.celular_apagar) { _, _ -> Baixados.remover(tela, item); montar() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun tamanho(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        else -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    }

    private fun montarTela(): View {
        val c = tela
        val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val topo = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, if (comVoltar) 8f else 20f), Ui.dp(c, 14f), Ui.dp(c, 16f), Ui.dp(c, 6f)) }
        // A seta existe sempre: na tela própria volta; na aba só aparece com uma série aberta.
        setaVoltar = ImageView(c).apply {
            setImageResource(R.drawable.ic_arrow_back); imageTintList = Ui.tingir(Ui.TEXTO)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p); contentDescription = c.getString(R.string.celular_voltar)
            Ui.tocavel(this); setOnClickListener { if (!voltar()) c.finish() }
            visibility = if (comVoltar) View.VISIBLE else View.GONE
        }
        topo.addView(setaVoltar, LinearLayout.LayoutParams(Ui.dp(c, 48f), Ui.dp(c, 48f)))
        topo.addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            titulo = Ui.texto(c, 26f, negrito = true).apply { text = c.getString(R.string.celular_downloads); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            subtitulo = Ui.texto(c, 13f, Ui.SECUNDARIO).apply { text = c.getString(R.string.celular_downloads_dica) }
            addView(titulo); addView(subtitulo)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        raiz.addView(topo)
        val miolo = FrameLayout(c)
        lista = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, Ui.dp(c, 24f)) }
        miolo.addView(ScrollView(c).apply { addView(lista) })
        vazio = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(FrameLayout(c).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Ui.CARTAO_FORTE) }
                addView(ImageView(c).apply { setImageResource(R.drawable.ic_arrow_down); imageTintList = Ui.tingir(Ui.ACENTO) },
                    FrameLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 40f), Gravity.CENTER))
            }, LinearLayout.LayoutParams(Ui.dp(c, 96f), Ui.dp(c, 96f)))
            addView(Ui.texto(c, 15f, Ui.SECUNDARIO).apply {
                text = c.getString(R.string.celular_downloads_vazio); gravity = Gravity.CENTER
                setPadding(Ui.dp(c, 32f), Ui.dp(c, 16f), Ui.dp(c, 32f), 0)
            })
        }
        miolo.addView(vazio, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        raiz.addView(miolo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return raiz
    }
}

/** A mesma lista numa tela própria (aberta pela ficha e pelo Mais). */
@UnstableApi
class DownloadsActivity : AppCompatActivity() {
    private val aba by lazy { AbaDownloads(this, comVoltar = true) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (!aba.voltar()) super.onBackPressed() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { background = Ui.fundoDaTela(context) }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()); v.setPadding(0, b.top, 0, b.bottom); insets
        }
        raiz.addView(aba.vista)
        setContentView(raiz)
        Baixados.retomar(this)
        aba.aoAbrir()
    }
}
