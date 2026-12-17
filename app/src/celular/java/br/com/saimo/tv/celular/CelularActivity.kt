package br.com.saimo.tv.celular

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.saimo.tv.AjustesActivity
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.Channel
import br.com.saimo.tv.Enderecos
import br.com.saimo.tv.Epg
import br.com.saimo.tv.Favorites
import br.com.saimo.tv.FontesDesativadas
import br.com.saimo.tv.MinhasListas
import br.com.saimo.tv.R
import br.com.saimo.tv.Remote
import br.com.saimo.tv.SemListaActivity
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ao vivo no celular: seções em pílulas, busca, favoritos e o "agora / a
 * seguir" do guia em cada canal. Tocar abre o player em tela cheia.
 *
 * Os canais e o guia são os do TV Box ([MinhasListas], [Remote], [Epg]); só a
 * tela é de toque.
 */
@UnstableApi
class CelularActivity : AppCompatActivity() {

    private lateinit var lista: RecyclerView
    private lateinit var secoes: RecyclerView
    private lateinit var contagem: TextView
    private lateinit var busca: EditText
    private lateinit var vazio: LinearLayout
    private lateinit var carregando: ProgressBar

    private val prateleira by lazy { PrateleiraEventos(this) }
    private val canais = CanaisAdapter()
    private val pilulas = SecoesAdapter()
    private lateinit var filtroDeLista: android.widget.TextView

    private var todos: List<Channel> = emptyList()
    private var numeros: Map<String, Int> = emptyMap()
    private var secaoEscolhida: String? = null
    private var filtro = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Chromecast.ligar(this)
        // Downloads que pararam quando o app fechou continuam.
        Baixados.retomar(this)
        // A última TV pareada volta sozinha (controle e som no fone).
        ConnectCliente.iniciar(this)
        setContentView(montarTela())
        Favorites.load(this)
        carregar()
        // Com dois perfis ou mais: "Quem está assistindo?" (a tela do TV Box, por toque).
        if (savedInstanceState == null && br.com.saimo.tv.Perfis.deveEscolherAoAbrir()) br.com.saimo.tv.PerfisActivity.abrir(this)
        // Versão nova (arquivos.celular no versao.json): oferece ao abrir.
        else if (savedInstanceState == null && !br.com.saimo.tv.BuildConfig.LOJA) atualizacao.ofertar()
    }

    private val atualizacao by lazy {
        br.com.saimo.tv.OfertaDeAtualizacao(this) { android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_SHORT).show() }
    }

    private var primeiraVez = true

    /** Voltar dentro de uma série aberta nos Downloads fecha a série, não o app. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (abaAtual == 2 && abaDownloads.voltar()) return; super.onBackPressed() }

    override fun onResume() {
        super.onResume()
        // Voltou do player ou dos Ajustes: favoritos e listas podem ter mudado.
        if (primeiraVez) { primeiraVez = false; return }
        mostrar()
        prateleira.atualizar()
        when (abaAtual) {
            1 -> abaOnDemand.aoAbrir()
            2 -> abaDownloads.aoAbrir()
            3 -> abaFavoritos.aoAbrir()
            4 -> abaMais.aoAbrir()
        }
        // Endereço novo (Ajustes): a lista dele é baixada já, não só na próxima abertura.
        lifecycleScope.launch(semDerrubar) {
            if (Remote.refresh(this@CelularActivity)) mostrar()
            Epg.load(this@CelularActivity) { runOnUiThread { canais.notifyDataSetChanged() } }
        }
    }

    // ---------- dados ----------

    private fun carregar() {
        lifecycleScope.launch(semDerrubar) {
            carregando.visibility = View.VISIBLE
            // Instalado por cima do app antigo: listas, addons e conta vêm dele.
            MigracaoDoAppAntigo.primeiraFase(this@CelularActivity)
            withContext(Dispatchers.IO) {
                if (Remote.channels.isEmpty() && Enderecos.canais != null) Remote.loadCached(this@CelularActivity)
                Epg.carregarCache(this@CelularActivity)
            }
            mostrar()
            // A lista do endereço pode ter mudado desde a última vez.
            if (Remote.refresh(this@CelularActivity)) mostrar()
            // Com os canais na mão: perfis, onde parou e favoritos do app antigo.
            if (todos.isNotEmpty()) {
                MigracaoDoAppAntigo.segundaFase(this@CelularActivity, MinhasListas.canaisDaTela())
                mostrar()
            }
            carregando.visibility = View.GONE
            Epg.load(this@CelularActivity) { runOnUiThread { canais.notifyDataSetChanged() } }
            prateleira.atualizar()
        }
        // O "agora" do guia anda: a lista se atualiza a cada minuto (e os jogos ao vivo).
        lifecycleScope.launch(semDerrubar) {
            while (true) { delay(60_000); canais.notifyDataSetChanged(); prateleira.atualizar() }
        }
    }

    private fun mostrar() {
        val semFiltro = CanaisDaPessoa.peneirar(this, FontesDesativadas.peneirarCanais(Categorias.ordenar(MinhasListas.canaisDaTela())))
        numeros = Categorias.ordenarFixo(semFiltro).mapIndexed { i, c -> c.name to i + 1 }.toMap()
        todos = br.com.saimo.tv.FiltroDeLista.aplicar(this, semFiltro)
        window.decorView.post { br.com.saimo.tv.CanaisRegionais.perguntarSePreciso(this) { mostrar() } }
        val rotulo = br.com.saimo.tv.FiltroDeLista.rotulo(this, semFiltro)
        filtroDeLista.visibility = if (rotulo == null) View.GONE else View.VISIBLE
        filtroDeLista.text = rotulo
        filtroDeLista.setOnClickListener { br.com.saimo.tv.FiltroDeLista.escolher(this, semFiltro) { mostrar() } }
        val semLista = todos.isEmpty() && Enderecos.canais == null && MinhasListas.todas().isEmpty()
        vazio.visibility = if (semLista) View.VISIBLE else View.GONE
        val nomes = buildList {
            add(TODOS)
            if (todos.any { Favorites.contains(it.name) }) add(Categorias.FAVORITOS)
            todos.map { Categorias.de(it) }.distinct().forEach { add(it) }
        }
        if (secaoEscolhida != null && secaoEscolhida !in nomes) secaoEscolhida = null
        pilulas.mostrar(nomes, secaoEscolhida ?: TODOS)
        filtrar()
    }

    private fun filtrar() {
        val termo = Epg.normalise(filtro)
        val visiveis = todos.filter { c ->
            val naSecao = when (secaoEscolhida) {
                null, TODOS -> true
                Categorias.FAVORITOS -> Favorites.contains(c.name)
                else -> Categorias.de(c) == secaoEscolhida
            }
            naSecao && (termo.isEmpty() || Epg.normalise(c.name).contains(termo))
        }
        canais.mostrar(visiveis)
        contagem.text = resources.getQuantityString(R.plurals.celular_canais, todos.size, todos.size)
    }

    private fun abrir(canal: Channel) = CanaisDaPessoa.abrir(this, canal.name) {
        val visiveis = canais.itens
        CanaisNoAr.lista = visiveis
        startActivity(Intent(this, CelularPlayerActivity::class.java)
            .putExtra(CelularPlayerActivity.EXTRA_INDICE, visiveis.indexOf(canal).coerceAtLeast(0)))
    }

    /** Segurar o canal: na TV conectada, trancar/destrancar, ocultar. */
    private fun opcoesDoCanal(canal: Channel) {
        val itens = mutableListOf<br.com.saimo.tv.Painel.Item>()
        if (ConnectCliente.conectado) itens += br.com.saimo.tv.Painel.Item(getString(R.string.celular_canal_ver_na_tv), icone = R.drawable.ic_cast) {
            CanaisDaPessoa.abrir(this, canal.name) {
                ConnectCliente.sintonizar(canal.name)
                android.widget.Toast.makeText(this, getString(R.string.celular_connect_na_tv, canal.name), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val trancado = CanaisDaPessoa.trancado(this, canal.name)
        itens += br.com.saimo.tv.Painel.Item(
            getString(if (trancado) R.string.celular_canal_destrancar_item else R.string.celular_canal_trancar),
            if (trancado) null else getString(R.string.celular_canal_trancar_dica),
            icone = if (trancado) R.drawable.ic_lock_open else R.drawable.ic_lock) {
            CanaisDaPessoa.alternarTranca(this, canal.name) { canais.notifyDataSetChanged() }
        }
        itens += br.com.saimo.tv.Painel.Item(getString(R.string.celular_canal_ocultar), getString(R.string.celular_canal_ocultar_dica), icone = R.drawable.ic_block) {
            CanaisDaPessoa.ocultar(this, canal.name)
            android.widget.Toast.makeText(this, getString(R.string.celular_canal_ocultou, canal.name), android.widget.Toast.LENGTH_LONG).show()
            mostrar()
        }
        br.com.saimo.tv.Painel.mostrar(this, canal.name, itens, subtitulo = getString(R.string.celular_canal_opcoes))
    }

    // ---------- tela ----------

    private fun montarAbaTv(): View {
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Topo: nome, quantos canais, busca e ajustes.
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(context, 20f), Ui.dp(context, 14f), Ui.dp(context, 12f), Ui.dp(context, 6f))
        }
        val titulos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titulos.addView(Ui.texto(this, 26f, negrito = true).apply { text = getString(R.string.app_name) })
        contagem = Ui.texto(this, 13f, Ui.SECUNDARIO)
        titulos.addView(contagem)
        topo.addView(titulos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topo.addView(BotaoApoie.criar(this))
        topo.addView(botaoIcone(R.drawable.ic_settings, getString(R.string.celular_ajustes)) {
            startActivity(Intent(this, AjustesActivity::class.java))
        })
        raiz.addView(topo)

        // "Lista: Todas" — só aparece com mais de uma lista.
        filtroDeLista = Ui.texto(this, 14f, negrito = true).apply {
            background = Ui.fundo(Ui.CARTAO, 14f, context)
            setPadding(Ui.dp(context, 16f), Ui.dp(context, 8f), Ui.dp(context, 16f), Ui.dp(context, 8f))
            visibility = View.GONE
            Ui.tocavel(this)
        }
        raiz.addView(filtroDeLista, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(Ui.dp(this@CelularActivity, 16f), 0, 0, Ui.dp(this@CelularActivity, 8f)) })

        busca = EditText(this).apply {
            hint = getString(R.string.celular_buscar_canal)
            setHintTextColor(Ui.FRACO)
            setTextColor(Ui.TEXTO)
            textSize = 16f
            isSingleLine = true
            background = Ui.fundo(Ui.CARTAO, 14f, context)
            setPadding(Ui.dp(context, 16f), Ui.dp(context, 12f), Ui.dp(context, 16f), Ui.dp(context, 12f))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = Ui.dp(context, 10f)
            compoundDrawableTintList = Ui.tingir(Ui.SECUNDARIO)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { filtro = s?.toString().orEmpty(); filtrar() }
            })
        }
        raiz.addView(busca, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(this@CelularActivity, 16f), Ui.dp(this@CelularActivity, 6f), Ui.dp(this@CelularActivity, 16f), Ui.dp(this@CelularActivity, 8f))
        })

        // Os jogos que passam agora, direto na aba (antes só dentro de Mais > Eventos).
        raiz.addView(prateleira.vista)

        secoes = RecyclerView(this).apply {
            // Sem guardar a altura medida: medida uma vez espremida (player em paisagem por cima,
            // teclado aberto), as pílulas ficavam fininhas para sempre, sem o texto.
            layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false).apply { isMeasurementCacheEnabled = false }
            adapter = pilulas
            clipToPadding = false
            setPadding(Ui.dp(context, 12f), 0, Ui.dp(context, 12f), Ui.dp(context, 6f))
        }
        raiz.addView(secoes)

        val miolo = FrameLayout(this)
        lista = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = canais
            clipToPadding = false
            setPadding(0, 0, 0, Ui.dp(context, 16f))
            setHasFixedSize(true)
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, estado: Int) {
                    if (estado == RecyclerView.SCROLL_STATE_DRAGGING) esconderTeclado()
                }
            })
        }
        miolo.addView(lista)
        carregando = ProgressBar(this).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO); visibility = View.GONE }
        miolo.addView(carregando, FrameLayout.LayoutParams(Ui.dp(this, 40f), Ui.dp(this, 40f), Gravity.CENTER))
        vazio = estadoVazio()
        miolo.addView(vazio, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        raiz.addView(miolo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return raiz
    }

    // ---------- abas ----------

    private lateinit var conteudo: FrameLayout
    private lateinit var barraAbas: LinearLayout
    private val abaTv by lazy { montarAbaTv() }
    private val abaOnDemand by lazy { AbaVod(this) }
    private val abaDownloads by lazy { AbaDownloads(this, comVoltar = false) }
    private val abaFavoritos by lazy { AbaFavoritos(this) }
    private val abaMais by lazy { AbaMais(this, ::pedirArquivo) }
    private var abaAtual = -1

    private fun montarTela(): View {
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.fundoDaTela(context)
        }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, barras.top, 0, barras.bottom)
            insets
        }
        conteudo = FrameLayout(this)
        raiz.addView(conteudo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        barraAbas = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.CARTAO)
            setPadding(0, Ui.dp(context, 6f), 0, Ui.dp(context, 6f))
        }
        listOf(
            R.drawable.ic_live_tv to R.string.celular_aba_tv,
            R.drawable.ic_movie to R.string.menu_on_demand,
            R.drawable.ic_arrow_down to R.string.celular_downloads,
            R.drawable.ic_star to R.string.celular_favoritos,
            R.drawable.ic_more to R.string.celular_mais,
        ).forEachIndexed { i, (icone, nome) ->
            barraAbas.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                Ui.tocavel(this)
                setOnClickListener { trocarAba(i) }
                addView(ImageView(context).apply { tag = "icone"; setImageResource(icone) },
                    LinearLayout.LayoutParams(Ui.dp(context, 24f), Ui.dp(context, 24f)))
                addView(Ui.texto(context, 11f).apply { tag = "nome"; text = getString(nome); gravity = Gravity.CENTER; setPadding(0, Ui.dp(context, 2f), 0, 0) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        raiz.addView(barraAbas)
        trocarAba(0)
        // O botão do controle da TV flutua sobre as abas enquanto há TV conectada.
        val camada = FrameLayout(this)
        camada.addView(raiz)
        botaoControle = BotaoControle(this)
        camada.addView(botaoControle, FrameLayout.LayoutParams(Ui.dp(this, 58f), Ui.dp(this, 58f), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = Ui.dp(this@CelularActivity, 18f); bottomMargin = Ui.dp(this@CelularActivity, 96f)
        })
        return camada
    }

    private var botaoControle: BotaoControle? = null
    private val ouvinteConnect = object : ConnectCliente.Ouvinte {
        override fun aoMudar() { botaoControle?.atualizar() }
    }

    private val repetirBusca = object : Runnable {
        override fun run() {
            // Enquanto não há TV conectada nem achada, procura de novo a cada meio minuto.
            if (!ConnectCliente.conectado && ConnectCliente.encontradas.isEmpty() && !ConnectCliente.procurando) ConnectCliente.procurar()
            botaoControle?.postDelayed(this, 30_000)
        }
    }

    override fun onStart() {
        super.onStart()
        ConnectCliente.assinar(ouvinteConnect)
        botaoControle?.atualizar()
        // Achar a TV na rede sozinho, sem a pessoa abrir o controle antes (Android 17 pede a permissão de rede local).
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"), 8)
        else { if (!ConnectCliente.conectado) ConnectCliente.procurar() }
        botaoControle?.removeCallbacks(repetirBusca); botaoControle?.postDelayed(repetirBusca, 30_000)
    }

    override fun onStop() {
        super.onStop(); ConnectCliente.cancelar(ouvinteConnect)
        botaoControle?.removeCallbacks(repetirBusca)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 8 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) ConnectCliente.procurar()
    }

    private fun trocarAba(i: Int) {
        if (i == abaAtual) return
        if (abaAtual == 2) abaDownloads.aoSair()
        abaAtual = i
        conteudo.removeAllViews()
        val vista = when (i) {
            // Lista adicionada ou tirada na aba Mais aparece ao voltar para cá.
            0 -> abaTv.also { if (!primeiraVez) mostrar() }
            1 -> abaOnDemand.vista.also { abaOnDemand.aoAbrir() }
            2 -> abaDownloads.vista.also { abaDownloads.aoAbrir() }
            3 -> abaFavoritos.vista.also { abaFavoritos.aoAbrir() }
            else -> abaMais.vista.also { abaMais.aoAbrir() }
        }
        (vista.parent as? ViewGroup)?.removeView(vista)
        conteudo.addView(vista)
        for (j in 0 until barraAbas.childCount) {
            val aba = barraAbas.getChildAt(j)
            val cor = if (j == i) Ui.ACENTO else Ui.SECUNDARIO
            aba.findViewWithTag<ImageView>("icone").imageTintList = Ui.tingir(cor)
            aba.findViewWithTag<TextView>("nome").setTextColor(cor)
        }
    }

    // Minhas listas por arquivo (aba Mais).
    private var alvoArquivo: String? = null
    private val seletorDeArquivo = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        br.com.saimo.tv.MinhasListasTela.aoEscolherArquivo(this, uri, alvoArquivo, ::pedirArquivo) { mostrar() }
    }

    private fun pedirArquivo(alvo: String?) {
        alvoArquivo = alvo
        runCatching { seletorDeArquivo.launch(arrayOf("*/*")) }
    }

    private fun estadoVazio(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        setPadding(Ui.dp(context, 32f), 0, Ui.dp(context, 32f), 0)
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_live_tv)
            imageTintList = Ui.tingir(Ui.SECUNDARIO)
        }, LinearLayout.LayoutParams(Ui.dp(context, 64f), Ui.dp(context, 64f)))
        addView(Ui.texto(context, 20f, negrito = true).apply {
            text = getString(R.string.celular_bem_vindo); gravity = Gravity.CENTER
            setPadding(0, Ui.dp(context, 12f), 0, Ui.dp(context, 6f))
        })
        addView(Ui.texto(context, 15f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_sem_lista); gravity = Gravity.CENTER })
        addView(Ui.texto(context, 16f, Ui.FUNDO, negrito = true).apply {
            text = getString(R.string.celular_adicionar_lista)
            gravity = Gravity.CENTER
            background = Ui.fundo(Ui.ACENTO, 24f, context)
            setPadding(Ui.dp(context, 28f), Ui.dp(context, 14f), Ui.dp(context, 28f), Ui.dp(context, 14f))
            Ui.tocavel(this)
            setOnClickListener { startActivity(Intent(context, SemListaActivity::class.java)) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = Ui.dp(context, 20f)
        })
    }

    private fun botaoIcone(icone: Int, descricao: String, aoTocar: () -> Unit) = ImageView(this).apply {
        setImageResource(icone)
        imageTintList = Ui.tingir(Ui.TEXTO)
        contentDescription = descricao
        val p = Ui.dp(context, 10f)
        setPadding(p, p, p, p)
        background = Ui.fundo(Ui.CARTAO, 24f, context)
        Ui.tocavel(this)
        setOnClickListener { aoTocar() }
        layoutParams = LinearLayout.LayoutParams(Ui.dp(context, 44f), Ui.dp(context, 44f)).apply { marginStart = Ui.dp(context, 8f) }
    }

    private fun esconderTeclado() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(busca.windowToken, 0)
        busca.clearFocus()
    }

    // ---------- seções ----------

    private inner class SecoesAdapter : RecyclerView.Adapter<SecoesAdapter.Holder>() {
        var nomes: List<String> = emptyList()
        var marcada: String = TODOS

        fun mostrar(novos: List<String>, escolhida: String) {
            nomes = novos; marcada = escolhida; notifyDataSetChanged()
        }

        inner class Holder(val v: TextView) : RecyclerView.ViewHolder(v)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(Ui.texto(parent.context, 14f, negrito = true).apply {
            setPadding(Ui.dp(context, 16f), Ui.dp(context, 9f), Ui.dp(context, 16f), Ui.dp(context, 9f))
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = Ui.dp(context, 4f); marginEnd = Ui.dp(context, 4f)
            }
            Ui.tocavel(this)
        })

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val nome = nomes[position]
            val ativa = nome == marcada
            holder.v.text = if (nome == TODOS) getString(R.string.celular_todos) else nome
            holder.v.setTextColor(if (ativa) Ui.FUNDO else Ui.TEXTO)
            holder.v.background = Ui.fundo(if (ativa) Ui.ACENTO else Ui.CARTAO, 20f, holder.v.context)
            holder.v.setOnClickListener {
                secaoEscolhida = nome
                marcada = nome
                notifyDataSetChanged()
                filtrar()
                lista.scrollToPosition(0)
            }
        }

        override fun getItemCount() = nomes.size
    }

    // ---------- canais ----------

    private inner class CanaisAdapter : RecyclerView.Adapter<CanaisAdapter.Holder>() {
        var itens: List<Channel> = emptyList()

        fun mostrar(novos: List<Channel>) { itens = novos; notifyDataSetChanged() }

        inner class Holder(raiz: View) : RecyclerView.ViewHolder(raiz) {
            val logo: ImageView = raiz.findViewWithTag("logo")
            val inicial: TextView = raiz.findViewWithTag("inicial")
            val numero: TextView = raiz.findViewWithTag("numero")
            val nome: TextView = raiz.findViewWithTag("nome")
            val agora: TextView = raiz.findViewWithTag("agora")
            val barra: ProgressBar = raiz.findViewWithTag("barra")
            val estrela: ImageView = raiz.findViewWithTag("estrela")
            val tv: ImageView = raiz.findViewWithTag("tv")
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val c = parent.context
            val linha = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Ui.dp(c, 16f), Ui.dp(c, 10f), Ui.dp(c, 8f), Ui.dp(c, 10f))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                Ui.tocavel(this)
            }
            val caixaLogo = FrameLayout(c).apply { background = Ui.fundo(Ui.CARTAO, 12f, c) }
            caixaLogo.addView(Ui.texto(c, 20f, Ui.SECUNDARIO, negrito = true).apply { tag = "inicial"; gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            caixaLogo.addView(ImageView(c).apply {
                tag = "logo"; scaleType = ImageView.ScaleType.FIT_CENTER
                val p = Ui.dp(c, 6f); setPadding(p, p, p, p)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            linha.addView(caixaLogo, LinearLayout.LayoutParams(Ui.dp(c, 64f), Ui.dp(c, 48f)))

            val textos = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(c, 14f), 0, Ui.dp(c, 8f), 0)
            }
            val cima = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            cima.addView(Ui.texto(c, 12f, Ui.ACENTO, negrito = true).apply { tag = "numero"; setPadding(0, 0, Ui.dp(c, 6f), 0) })
            cima.addView(Ui.texto(c, 16f, negrito = true).apply { tag = "nome"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
            textos.addView(cima)
            textos.addView(Ui.texto(c, 13f, Ui.SECUNDARIO).apply { tag = "agora"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
            textos.addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
                tag = "barra"; max = 1000
                progressTintList = Ui.tingir(Ui.ACENTO)
                progressBackgroundTintList = Ui.tingir(Ui.CARTAO_FORTE)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 4f)).apply { topMargin = Ui.dp(c, 6f) })
            linha.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            linha.addView(ImageView(c).apply {
                tag = "tv"; setImageResource(R.drawable.ic_cast)
                val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
                contentDescription = c.getString(R.string.celular_transmitir)
                Ui.tocavel(this)
            }, LinearLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 44f)))
            linha.addView(ImageView(c).apply {
                tag = "estrela"
                val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
                Ui.tocavel(this)
            }, LinearLayout.LayoutParams(Ui.dp(c, 44f), Ui.dp(c, 44f)))
            return Holder(linha)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val canal = itens[position]
            holder.nome.text = canal.name
            holder.numero.text = numeros[canal.name]?.toString().orEmpty()
            holder.inicial.text = canal.name.trim().take(1).uppercase()
            holder.inicial.visibility = View.VISIBLE
            val logo = canal.logo
            if (logo.isNullOrBlank()) {
                holder.logo.setImageDrawable(null)
            } else {
                holder.logo.load(logo) {
                    crossfade(true)
                    listener(onSuccess = { _, _ -> holder.inicial.visibility = View.INVISIBLE })
                }
            }
            val nn = Epg.nowNext(canal.name)
            if (nn != null) {
                val agora = System.currentTimeMillis()
                holder.agora.text = nn.second?.let { getString(R.string.celular_agora_depois, nn.first.title, it.title) } ?: nn.first.title
                holder.barra.visibility = View.VISIBLE
                holder.barra.progress = (nn.first.progress(agora) * 1000).toInt()
            } else {
                holder.agora.text = Categorias.de(canal)
                holder.barra.visibility = View.GONE
            }
            val favorito = Favorites.contains(canal.name)
            holder.estrela.setImageResource(if (favorito) R.drawable.ic_star else R.drawable.ic_star_outline)
            holder.estrela.imageTintList = Ui.tingir(if (favorito) Ui.ACENTO else Ui.FRACO)
            holder.estrela.contentDescription = getString(if (favorito) R.string.opcoes_desfavoritar else R.string.opcoes_favoritar)
            holder.estrela.setOnClickListener {
                Favorites.toggle(this@CelularActivity, canal.name)
                mostrar()
            }
            // Transmitir para a TV pelo Saimo Connect: um toque (direto se já conectado; senão abre a folha com as TVs).
            holder.tv.imageTintList = Ui.tingir(if (ConnectCliente.conectado) Ui.ACENTO else Ui.FRACO)
            holder.tv.setOnClickListener {
                CanaisDaPessoa.abrir(this@CelularActivity, canal.name) { TransmitirParaTv.transmitir(this@CelularActivity, TransmitirParaTv.Conteudo.Canal(canal.name)) }
            }
            holder.itemView.setOnClickListener { abrir(canal) }
            // Segurar: opções do canal (na TV conectada, trancar, ocultar).
            holder.itemView.setOnLongClickListener { opcoesDoCanal(canal); true }
            // Cadeado ao lado do nome do canal trancado.
            val trancado = CanaisDaPessoa.trancado(this@CelularActivity, canal.name)
            holder.nome.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (trancado) R.drawable.ic_lock else 0, 0)
            holder.nome.compoundDrawablePadding = Ui.dp(this@CelularActivity, 6f)
            holder.nome.compoundDrawableTintList = Ui.tingir(Ui.SECUNDARIO)
        }

        override fun getItemCount() = itens.size
    }

    companion object {
        private const val TODOS = "\u0000todos"
    }
}

/** Os canais que o player percorre (a lista que estava na tela ao tocar). */
internal object CanaisNoAr {
    @Volatile var lista: List<Channel> = emptyList()
}
