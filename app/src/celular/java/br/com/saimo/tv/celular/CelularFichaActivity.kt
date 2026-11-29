package br.com.saimo.tv.celular

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.saimo.tv.Alvo
import br.com.saimo.tv.AtorActivity
import br.com.saimo.tv.Detalhes
import br.com.saimo.tv.Generos
import br.com.saimo.tv.PlayerActivity
import br.com.saimo.tv.Progresso
import br.com.saimo.tv.R
import br.com.saimo.tv.Titulos
import br.com.saimo.tv.Vod
import br.com.saimo.tv.VodFavoritos
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import coil3.request.transformations
import coil3.transform.CircleCropTransformation
import kotlinx.coroutines.launch

/**
 * A ficha de um filme ou série no celular: imagem larga, capa, ano, duração,
 * nota, sinopse, assistir ou continuar, favoritar, temporadas com os
 * episódios (nome, imagem e o quanto já foi visto), elenco e parecidos.
 *
 * Os dados são os do TV Box ([Detalhes], [Titulos], [Progresso]); o vídeo abre
 * no player dele, que no celular já funciona pelo toque.
 */
@UnstableApi
class CelularFichaActivity : AppCompatActivity() {

    private lateinit var alvo: Alvo
    private lateinit var fundo: ImageView
    private lateinit var capa: ImageView
    private lateinit var titulo: TextView
    private lateinit var info: TextView
    private lateinit var sinopse: TextView
    private lateinit var assistir: TextView
    private lateinit var favorito: TextView
    private lateinit var baixar: TextView
    private lateinit var carregando: ProgressBar
    private lateinit var blocoTemporadas: LinearLayout
    private lateinit var temporadas: LinearLayout
    private lateinit var episodios: LinearLayout
    private lateinit var blocoElenco: LinearLayout
    private lateinit var elenco: LinearLayout
    private lateinit var blocoParecidos: LinearLayout
    private val parecidos by lazy { CapasAdapter(lifecycleScope) { abrirFicha(it.alvo) } }

    private var resolvido: Titulos.Resolvido? = null
    private var temporadaAberta = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alvo = Alvo.de(intent) ?: run { finish(); return }
        setContentView(montarTela())
        titulo.text = alvo.nomeCompleto
        atualizarFavorito()
        carregar()
    }

    override fun onResume() {
        super.onResume()
        // Voltou do player: o ponto e os episódios vistos mudaram.
        resolvido?.let { atualizarAssistir(it); if (it.serie) mostrarTemporada(temporadaAberta) }
    }

    // ---------- dados ----------

    private fun carregar() {
        lifecycleScope.launch(semDerrubar) {
            Generos.carregar(this@CelularFichaActivity)
            Generos.capa(alvo.nomeCompleto, alvo.serie)?.let { mostrarCapa(it) }
            val id = alvo.tmdbId.takeIf { it > 0 }
                ?: alvo.colecao.takeIf { it.isNotEmpty() }?.let { tipo ->
                    runCatching {
                        Vod.colecao(this@CelularFichaActivity, tipo)
                            .firstOrNull { it.titulo.equals(alvo.titulo, ignoreCase = true) }?.tmdbId?.toIntOrNull()
                    }.getOrNull()
                }
            Detalhes.de(alvo.titulo, alvo.serie, id, alvo.imdbId.ifBlank { null })?.let { mostrar(it) }
        }
        lifecycleScope.launch(semDerrubar) {
            val r = Titulos.resolver(this@CelularFichaActivity, alvo)
            carregando.visibility = View.GONE
            if (r == null) {
                assistir.text = getString(R.string.celular_sem_fontes)
                assistir.alpha = 0.5f
                return@launch
            }
            resolvido = r
            atualizarAssistir(r)
            if (r.serie && r.temporadas.isNotEmpty()) {
                temporadaAberta = Titulos.ondeContinuar(this@CelularFichaActivity, r)?.temporada ?: r.temporadas.first()
                montarTemporadas(r)
            }
            if (r.tmdbId > 0) {
                val lista = Detalhes.parecidos(this@CelularFichaActivity, r.tmdbId, r.serie)
                if (lista.isNotEmpty()) {
                    parecidos.mostrar(lista.map { t ->
                        Poster(Alvo(t.achado.titulo, t.achado.serie, t.achado.letra, t.achado.ano), t.capa.orEmpty())
                    })
                    blocoParecidos.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun mostrar(f: Detalhes.Ficha) {
        f.fundo?.let { fundo.load(it) { crossfade(true) } }
        f.capa?.let { mostrarCapa(it) }
        if (f.titulo.isNotBlank()) titulo.text = f.titulo
        info.text = listOfNotNull(
            f.ano.ifBlank { alvo.ano }.ifBlank { null },
            f.duracao?.let { if (alvo.serie) getString(R.string.celular_min_ep, it) else duracao(it) },
            f.temporadas?.let { resources.getQuantityString(R.plurals.celular_temporadas, it, it) },
            f.classificacao,
            if (f.nota > 0) "★ %.1f".format(f.nota) else null,
            f.generos.take(3).joinToString(", ").ifBlank { null },
        ).joinToString("  ·  ")
        sinopse.text = f.sinopse.ifBlank { f.frase }
        sinopse.visibility = if (sinopse.text.isNullOrBlank()) View.GONE else View.VISIBLE
        if (f.elenco.isNotEmpty()) {
            elenco.removeAllViews()
            f.elenco.take(20).forEach { elenco.addView(pessoa(it)) }
            blocoElenco.visibility = View.VISIBLE
        }
    }

    private var capaUrl = ""
    private fun mostrarCapa(url: String) { capaUrl = url; capa.load(url) { crossfade(true) } }

    private fun duracao(min: Int) = if (min >= 60) "${min / 60}h ${min % 60}min" else "${min}min"

    // ---------- assistir ----------

    private fun atualizarAssistir(r: Titulos.Resolvido) {
        if (r.serie) {
            val ep = Titulos.ondeContinuar(this, r)
            val comecou = ep != null && (Progresso.posicao(this, r.chave(ep)) > 0 || Progresso.ultimoEpisodio(this, r.nomeChave) != null)
            assistir.text = when {
                ep == null -> getString(R.string.celular_assistir)
                comecou -> getString(R.string.celular_continuar_ep, ep.temporada, ep.numero)
                else -> getString(R.string.celular_assistir_ep, ep.temporada, ep.numero)
            }
            assistir.setOnClickListener {
                if (ep != null) PlayerActivity.abrir(this, alvo, ep.temporada, ep.numero) else PlayerActivity.abrir(this, alvo)
            }
        } else {
            val fracao = Progresso.fracao(this, r.chave(null))
            assistir.text = getString(if (fracao != null && fracao in 0.01f..0.95f) R.string.celular_continuar_filme else R.string.celular_assistir)
            assistir.setOnClickListener { PlayerActivity.abrir(this, alvo) }
        }
        atualizarBaixar(r)
    }

    /** Filme: baixar, o andamento ou "baixado" (toca sem internet). Série: cada episódio tem o seu. */
    private fun atualizarBaixar(r: Titulos.Resolvido) {
        if (r.serie) { baixar.visibility = View.GONE; return }
        baixar.visibility = View.VISIBLE
        val item = Baixados.de(this, alvo)
        val pronto = item?.let { Baixados.arquivoPronto(this, it) }
        baixar.text = getString(when {
            pronto != null -> R.string.celular_assistir_baixado
            item != null -> R.string.celular_baixando_curto
            else -> R.string.celular_baixar
        })
        baixar.setOnClickListener {
            when {
                pronto != null -> PlayerActivity.abrir(this, alvo, directUrl = pronto)
                item != null -> startActivity(android.content.Intent(this, DownloadsActivity::class.java))
                else -> pedirDownload(r, null)
            }
        }
    }

    /** Com mais de uma fonte, pergunta qual baixar (versão e servidor); com uma só, baixa direto. */
    private fun pedirDownload(r: Titulos.Resolvido, ep: Titulos.Ep?) {
        val fontes = ep?.fontes ?: r.filme?.fontes
        val lista = if (fontes != null) Baixados.opcoes(fontes) else emptyList()
        if (lista.size <= 1) { comecarDownload(r, ep, lista.firstOrNull()); return }
        val porVersao = lista.groupBy { it.versao }
        br.com.saimo.tv.Painel.mostrar(this, getString(R.string.celular_baixar_qual_fonte), lista.map { o ->
            val n = porVersao[o.versao].orEmpty().indexOf(o) + 1
            val host = runCatching { android.net.Uri.parse(o.url).host?.removePrefix("www.") }.getOrNull().orEmpty()
            br.com.saimo.tv.Painel.Item(Titulos.rotulo(o.versao) + " · " + getString(R.string.celular_fonte_n, n), host.ifBlank { null }, icone = R.drawable.ic_arrow_down) {
                comecarDownload(r, ep, o)
            }
        })
    }

    private fun comecarDownload(r: Titulos.Resolvido, ep: Titulos.Ep?, escolhida: Baixados.Opcao?) {
        lifecycleScope.launch(semDerrubar) {
            val ok = Baixados.baixar(this@CelularFichaActivity, r, ep, capaUrl, escolhida)
            Toast.makeText(this@CelularFichaActivity, if (ok) R.string.celular_download_comecou else R.string.celular_sem_baixavel, Toast.LENGTH_LONG).show()
            atualizarBaixar(r)
            if (r.serie) mostrarTemporada(temporadaAberta)
        }
    }

    private fun atualizarFavorito() {
        val marcado = VodFavoritos.contem(this, alvo.titulo, alvo.serie, alvo.ano)
        favorito.text = getString(if (marcado) R.string.celular_nos_favoritos else R.string.celular_favoritar)
        favorito.setCompoundDrawablesRelativeWithIntrinsicBounds(if (marcado) R.drawable.ic_star else R.drawable.ic_star_outline, 0, 0, 0)
    }

    // ---------- temporadas ----------

    private fun montarTemporadas(r: Titulos.Resolvido) {
        temporadas.removeAllViews()
        for (t in r.temporadas) {
            temporadas.addView(Ui.texto(this, 14f, negrito = true).apply {
                tag = t
                text = getString(R.string.celular_temporada_n, t)
                setPadding(Ui.dp(context, 16f), Ui.dp(context, 9f), Ui.dp(context, 16f), Ui.dp(context, 9f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = Ui.dp(context, 8f)
                }
                Ui.tocavel(this)
                setOnClickListener { mostrarTemporada(t) }
            })
        }
        blocoTemporadas.visibility = View.VISIBLE
        mostrarTemporada(temporadaAberta)
    }

    private fun mostrarTemporada(t: Int) {
        val r = resolvido ?: return
        temporadaAberta = t
        for (i in 0 until temporadas.childCount) {
            val v = temporadas.getChildAt(i) as TextView
            val ativa = v.tag == t
            v.setTextColor(if (ativa) Ui.FUNDO else Ui.TEXTO)
            v.background = Ui.fundo(if (ativa) Ui.ACENTO else Ui.CARTAO, 20f, this)
        }
        val eps = r.episodios.filter { it.temporada == t }
        episodios.removeAllViews()
        eps.forEach { episodios.addView(linhaEpisodio(r, it, null)) }
        if (r.tmdbId > 0) lifecycleScope.launch(semDerrubar) {
            val info = Detalhes.temporada(r.tmdbId, t).associateBy { it.numero }
            if (temporadaAberta != t || info.isEmpty()) return@launch
            episodios.removeAllViews()
            eps.forEach { episodios.addView(linhaEpisodio(r, it, info[it.numero])) }
        }
    }

    private fun linhaEpisodio(r: Titulos.Resolvido, ep: Titulos.Ep, tmdb: Detalhes.EpisodioTmdb?): View {
        val c = this
        val chave = r.chave(ep)
        val fracao = Progresso.fracao(c, chave)
        val linha = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(c, 8f), 0, Ui.dp(c, 8f))
            Ui.tocavel(this)
            setOnClickListener { PlayerActivity.abrir(c, alvo, ep.temporada, ep.numero) }
        }
        val quadro = FrameLayout(c).apply { background = Ui.fundo(Ui.CARTAO, 8f, c); clipToOutline = true }
        quadro.addView(Ui.texto(c, 16f, Ui.SECUNDARIO, negrito = true).apply { text = "E${ep.numero}"; gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (!tmdb?.imagem.isNullOrBlank()) quadro.addView(ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            load(tmdb!!.imagem) { crossfade(true) }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (fracao != null && fracao > 0f) quadro.addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = (fracao * 1000).toInt()
            progressTintList = Ui.tingir(Ui.ACENTO); progressBackgroundTintList = Ui.tingir(0x66000000)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 4f), Gravity.BOTTOM))
        linha.addView(quadro, LinearLayout.LayoutParams(Ui.dp(c, 128f), Ui.dp(c, 72f)))
        val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 12f), 0, 0, 0) }
        val visto = Progresso.visto(c, chave)
        textos.addView(Ui.texto(c, 15f, negrito = true).apply {
            text = buildString {
                append("${ep.numero}. ")
                append(tmdb?.nome?.takeIf { it.isNotBlank() } ?: getString(R.string.celular_episodio_n, ep.numero))
                if (visto) append("  ✓")
            }
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val detalhe = listOfNotNull(tmdb?.duracao?.let { "${it}min" }, ep.versoes.joinToString(" · ") { Titulos.rotulo(it) }.ifBlank { null })
            .joinToString("  ·  ")
        if (detalhe.isNotBlank()) textos.addView(Ui.texto(c, 12f, Ui.SECUNDARIO).apply { text = detalhe })
        tmdb?.sinopse?.takeIf { it.isNotBlank() }?.let { s ->
            textos.addView(Ui.texto(c, 12f, Ui.FRACO).apply { text = s; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        }
        linha.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Transmitir este episódio para a TV (Saimo Connect).
        linha.addView(ImageView(c).apply {
            setImageResource(R.drawable.ic_cast)
            imageTintList = Ui.tingir(if (ConnectCliente.conectado) Ui.ACENTO else Ui.SECUNDARIO)
            contentDescription = getString(R.string.celular_transmitir)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
            Ui.tocavel(this)
            setOnClickListener {
                TransmitirParaTv.transmitir(this@CelularFichaActivity, TransmitirParaTv.Conteudo.Vod(alvo, ep.temporada, ep.numero, capaUrl.ifBlank { null },
                    Progresso.posicao(c, chave)))
            }
        }, LinearLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 44f)))
        val baixado = Baixados.de(c, alvo, ep.temporada, ep.numero)
        val pronto = baixado?.let { Baixados.arquivoPronto(c, it) }
        linha.addView(ImageView(c).apply {
            setImageResource(if (pronto != null) R.drawable.ic_check else R.drawable.ic_arrow_down)
            imageTintList = Ui.tingir(if (baixado != null) Ui.ACENTO else Ui.SECUNDARIO)
            contentDescription = getString(R.string.celular_baixar)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
            Ui.tocavel(this)
            setOnClickListener {
                when {
                    pronto != null -> PlayerActivity.abrir(c, alvo, ep.temporada, ep.numero, directUrl = pronto)
                    baixado != null -> startActivity(android.content.Intent(c, DownloadsActivity::class.java))
                    else -> pedirDownload(r, ep)
                }
            }
        }, LinearLayout.LayoutParams(Ui.dp(c, 44f), Ui.dp(c, 44f)))
        return linha
    }

    private fun pessoa(p: Detalhes.Pessoa): View {
        val c = this
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 84f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = Ui.dp(c, 6f) }
            Ui.tocavel(this)
            setOnClickListener { AtorActivity.abrir(c, p) }
            val foto = FrameLayout(c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.CARTAO) } }
            foto.addView(Ui.texto(c, 22f, Ui.SECUNDARIO, negrito = true).apply { text = p.nome.take(1); gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (!p.foto.isNullOrBlank()) foto.addView(ImageView(c).apply {
                load(p.foto) { crossfade(true); transformations(CircleCropTransformation()) }
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(foto, LinearLayout.LayoutParams(Ui.dp(c, 68f), Ui.dp(c, 68f)))
            addView(Ui.texto(c, 12f).apply { text = p.nome; gravity = Gravity.CENTER; maxLines = 2; setPadding(0, Ui.dp(c, 4f), 0, 0) })
            if (p.papel.isNotBlank()) addView(Ui.texto(c, 11f, Ui.SECUNDARIO).apply { text = p.papel; gravity = Gravity.CENTER; maxLines = 1 })
        }
    }

    // ---------- tela ----------

    private fun montarTela(): View {
        val c = this
        val rolagem = ScrollView(c).apply { background = Ui.fundoDaTela(context); isFillViewport = true }
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, Ui.dp(c, 24f)) }
        rolagem.addView(col)

        // Imagem larga com a capa por cima, no pé.
        val cabeca = FrameLayout(c)
        fundo = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Ui.CARTAO) }
        cabeca.addView(fundo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 230f)))
        cabeca.addView(View(c).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x33000000, 0x660A0A0F, Ui.FUNDO))
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 230f)))
        val voltar = ImageView(c).apply {
            setImageResource(R.drawable.ic_arrow_back); imageTintList = Ui.tingir(Ui.TEXTO)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
            background = Ui.fundo(0x88000000.toInt(), 24f, c)
            contentDescription = getString(R.string.celular_voltar)
            Ui.tocavel(this); setOnClickListener { finish() }
        }
        cabeca.addView(voltar, FrameLayout.LayoutParams(Ui.dp(c, 44f), Ui.dp(c, 44f)).apply { leftMargin = Ui.dp(c, 12f); topMargin = Ui.dp(c, 12f) })
        ViewCompat.setOnApplyWindowInsetsListener(voltar) { v, insets ->
            (v.layoutParams as FrameLayout.LayoutParams).topMargin = Ui.dp(c, 12f) + insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.requestLayout(); insets
        }
        val linhaCapa = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 150f), Ui.dp(c, 16f), 0)
        }
        capa = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.fundo(Ui.CARTAO, 10f, c); clipToOutline = true
        }
        linhaCapa.addView(capa, LinearLayout.LayoutParams(Ui.dp(c, 104f), Ui.dp(c, 156f)))
        val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 14f), 0, 0, Ui.dp(c, 4f)) }
        titulo = Ui.texto(c, 22f, negrito = true).apply { maxLines = 3 }
        info = Ui.texto(c, 13f, Ui.SECUNDARIO).apply { setPadding(0, Ui.dp(c, 6f), 0, 0) }
        textos.addView(titulo); textos.addView(info)
        linhaCapa.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        cabeca.addView(linhaCapa)
        col.addView(cabeca)

        // Ações.
        val acoes = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 18f), Ui.dp(c, 16f), 0)
        }
        assistir = Ui.texto(c, 16f, Ui.FUNDO, negrito = true).apply {
            text = getString(R.string.celular_assistir)
            gravity = Gravity.CENTER
            background = Ui.fundo(Ui.ACENTO, 24f, c)
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 13f), Ui.dp(c, 16f), Ui.dp(c, 13f))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_play, 0, 0, 0)
            compoundDrawableTintList = Ui.tingir(Ui.FUNDO)
            compoundDrawablePadding = Ui.dp(c, 6f)
            Ui.tocavel(this)
        }
        acoes.addView(assistir, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        favorito = Ui.texto(c, 15f, negrito = true).apply {
            gravity = Gravity.CENTER
            background = Ui.fundo(Ui.CARTAO, 24f, c)
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 13f), Ui.dp(c, 16f), Ui.dp(c, 13f))
            compoundDrawableTintList = Ui.tingir(Ui.ACENTO)
            compoundDrawablePadding = Ui.dp(c, 6f)
            Ui.tocavel(this)
            setOnClickListener {
                val marcado = VodFavoritos.alternar(c, VodFavoritos.Item(alvo.titulo, alvo.serie, alvo.letra, alvo.ano))
                Toast.makeText(c, if (marcado) R.string.vod_ficha_favorito else R.string.inicio_desfavoritar, Toast.LENGTH_SHORT).show()
                atualizarFavorito()
            }
        }
        acoes.addView(favorito, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(c, 10f)
        })
        col.addView(acoes)
        // Saimo Connect: manda este título para a TV (do ponto em que parou aqui). Conectado: direto; senão, a folha com as TVs.
        col.addView(Ui.texto(c, 15f, negrito = true).apply {
            text = if (ConnectCliente.conectado) getString(R.string.celular_connect_assistir_na_tv, ConnectCliente.tv?.nome ?: "TV") else getString(R.string.celular_transmitir)
            tag = "transmitir"
            gravity = Gravity.CENTER
            background = Ui.fundo(Ui.CARTAO, 24f, c)
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 12f), Ui.dp(c, 16f), Ui.dp(c, 12f))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_cast, 0, 0, 0)
            compoundDrawableTintList = Ui.tingir(Ui.ACENTO); compoundDrawablePadding = Ui.dp(c, 6f)
            Ui.tocavel(this)
            setOnClickListener {
                val r = resolvido
                val ep = r?.let { Titulos.ondeContinuar(c, it) }
                TransmitirParaTv.transmitir(this@CelularFichaActivity, TransmitirParaTv.Conteudo.Vod(alvo, ep?.temporada ?: 0, ep?.numero ?: 0,
                    capaUrl.ifBlank { null }, r?.let { Progresso.posicao(c, it.chave(ep)) } ?: 0))
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(c, 16f), Ui.dp(c, 10f), Ui.dp(c, 16f), 0)
        })
        baixar = Ui.texto(c, 15f, negrito = true).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = Ui.fundo(Ui.CARTAO, 24f, c)
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 12f), Ui.dp(c, 16f), Ui.dp(c, 12f))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_arrow_down, 0, 0, 0)
            compoundDrawableTintList = Ui.tingir(Ui.ACENTO)
            compoundDrawablePadding = Ui.dp(c, 6f)
            Ui.tocavel(this)
        }
        col.addView(baixar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(c, 16f), Ui.dp(c, 10f), Ui.dp(c, 16f), 0)
        })

        carregando = ProgressBar(c).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO) }
        col.addView(carregando, LinearLayout.LayoutParams(Ui.dp(c, 32f), Ui.dp(c, 32f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.dp(c, 12f)
        })

        sinopse = Ui.texto(c, 15f, Ui.SECUNDARIO).apply {
            setLineSpacing(0f, 1.2f)
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 16f), Ui.dp(c, 16f), 0)
        }
        col.addView(sinopse)

        // Temporadas e episódios.
        blocoTemporadas = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        blocoTemporadas.addView(secao(getString(R.string.celular_episodios)))
        temporadas = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Ui.dp(c, 16f), 0, Ui.dp(c, 16f), Ui.dp(c, 6f)) }
        blocoTemporadas.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(temporadas) })
        episodios = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 16f), 0, Ui.dp(c, 16f), 0) }
        blocoTemporadas.addView(episodios)
        col.addView(blocoTemporadas)

        // Elenco.
        blocoElenco = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        blocoElenco.addView(secao(getString(R.string.celular_elenco)))
        elenco = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Ui.dp(c, 16f), 0, Ui.dp(c, 16f), 0) }
        blocoElenco.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(elenco) })
        col.addView(blocoElenco)

        // Parecidos.
        blocoParecidos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        blocoParecidos.addView(secao(getString(R.string.celular_parecidos)))
        blocoParecidos.addView(RecyclerView(c).apply {
            layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false)
            adapter = parecidos
            clipToPadding = false
            setPadding(Ui.dp(c, 11f), 0, Ui.dp(c, 11f), 0)
        })
        col.addView(blocoParecidos)
        return rolagem
    }

    private fun secao(texto: String) = Ui.texto(this, 17f, negrito = true).apply {
        text = texto
        setPadding(Ui.dp(context, 16f), Ui.dp(context, 22f), Ui.dp(context, 16f), Ui.dp(context, 10f))
    }
}
