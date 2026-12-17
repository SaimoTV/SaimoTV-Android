package br.com.saimo.tv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Ajustes: cada linha mostra o valor atual e OK troca.
 *
 * Tudo aqui tem um padrão bom — ninguém precisa passar por esta tela para o
 * app funcionar bem. Ela existe para quem quer legenda maior, prefere
 * legendado, quer abrir direto no último canal, ou precisa do número do
 * aparelho para pedir ajuda.
 */
@UnstableApi
class AjustesActivity : TelaComMenu() {

    override val aba = Aba.AJUSTES


    companion object {
        fun abrir(context: Context) = context.startActivity(Intent(context, AjustesActivity::class.java))
    }

    private sealed interface Linha
    private data class Secao(val nome: String) : Linha
    private data class Opcao(val nome: String, val valor: () -> String, val destaque: Boolean = false, val acao: () -> Unit) : Linha

    /** Um grupo de ajustes: a tela abre com a lista deles e OK entra em um. */
    private class Categoria(val nome: String, val sobre: String, val itens: () -> List<Linha>)

    /** O grupo aberto (nulo = a lista de grupos). */
    private var aberta: Categoria? = null
    /** Linha do grupo na lista de grupos, para o foco voltar a ela. */
    private var posicaoDaCategoria = RecyclerView.NO_POSITION

    private lateinit var lista: RecyclerView
    private val adaptador = Adaptador()
    private val atualizacao by lazy { OfertaDeAtualizacao(this) { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() } }

    /// Minhas listas: lista a atualizar pelo arquivo (nulo = lista nova).
    private var alvoArquivo: String? = null
    private val seletorDeArquivo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        MinhasListasTela.aoEscolherArquivo(this, uri, alvoArquivo, ::pedirArquivo) { redesenhar() }
    }

    private val permissaoDePastas = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) MinhasListasTela.mostrarArquivos(this, alvoArquivo, ::pedirArquivo) { redesenhar() }
        else Toast.makeText(this, "Sem permissão para ver os arquivos. Use o link da lista.", Toast.LENGTH_LONG).show()
    }

    /**
     * Seletor de arquivos do sistema (SAF). Muitas TVs trazem só um "stub" no
     * lugar (a pessoa veria um aviso em inglês) ou nenhum app: aí a escolha é
     * feita numa lista própria dos .m3u de Download/Documents.
     */
    private fun pedirArquivo(alvo: String?) {
        alvoArquivo = alvo
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        val dono = intent.resolveActivity(packageManager)?.packageName
        if (dono == null || dono == "com.android.tv.frameworkpackagestubs") { listarPastas(); return }
        try {
            seletorDeArquivo.launch(arrayOf("*/*"))
        } catch (e: ActivityNotFoundException) {
            listarPastas()
        }
    }

    private fun listarPastas() {
        val precisa = android.os.Build.VERSION.SDK_INT in 23..32 &&
            checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
        if (precisa) permissaoDePastas.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        else MinhasListasTela.mostrarArquivos(this, alvoArquivo, ::pedirArquivo) { redesenhar() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ajustes)
        findViewById<TextView>(R.id.ajustesSobre).text = getString(R.string.ajustes_sobre,
            BuildConfig.VERSION_NAME, Preferencias.idCurto(this))
        lista = findViewById(R.id.ajustesLista)
        lista.layoutManager = LinearLayoutManager(this)
        lista.adapter = adaptador
        // Recriada (ex.: depois de trocar o tamanho do texto): volta ao mesmo grupo.
        savedInstanceState?.getString("ajustes.grupo")?.let { nome -> aberta = (categorias() + oQueMostrar()).firstOrNull { it.nome == nome } }
        posicaoDaCategoria = savedInstanceState?.getInt("ajustes.posGrupo", RecyclerView.NO_POSITION) ?: RecyclerView.NO_POSITION
        adaptador.linhas = linhas()
        focarQuandoPronto { lista.findViewHolderForAdapterPosition(if (aberta != null) 1 else 0)?.itemView }
        // VOLTAR dentro de um grupo volta à lista de grupos, no mesmo lugar.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (aberta != null) { fecharCategoria(); return }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
        // No perfil Kids os Ajustes pedem o código: a criança não mexe nas listas nem nos ajustes.
        val perfil = Perfis.ativo()
        if (savedInstanceState == null && perfil.kids && Perfis.pedeCodigo(perfil)) {
            lista.visibility = android.view.View.INVISIBLE
            CaixaDeCodigo.pedir(this, "Código do perfil ${perfil.nome}", "Os Ajustes ficam trancados no perfil Kids. Digite o código para abrir.",
                listOf("Código"), { v ->
                    if (Perfis.conferirCodigo(perfil, v[0])) { lista.visibility = android.view.View.VISIBLE; null } else "Código errado. Tente de novo."
                }, aoCancelar = { finish() })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        aberta?.let { outState.putString("ajustes.grupo", it.nome) }
        outState.putInt("ajustes.posGrupo", posicaoDaCategoria)
    }

    override fun onResume() {
        super.onResume()
        if (::lista.isInitialized) redesenhar()
    }

    private fun simNao(v: Boolean) = getString(if (v) R.string.ajustes_ligado else R.string.ajustes_desligado)

    private fun rotuloUpscaling(modo: String) = getString(
        when (modo) {
            Upscaling.NITIDEZ_HD -> R.string.ajustes_upscaling_hd
            Upscaling.SUPER_4K -> R.string.ajustes_upscaling_4k
            else -> R.string.ajustes_upscaling_off
        }
    )

    private fun rotuloZeroDelay(modo: String) = when (modo) {
        "equilibrado" -> "Equilibrado (Recomendado)"
        "agressivo" -> "Agressivo (Ultra Ao Vivo)"
        else -> "Desligado"
    }

    private fun linhas(): List<Linha> {
        aberta?.let { c -> return listOf<Linha>(Secao(c.nome)) + c.itens() }
        return listOf<Linha>(
            // Conta Saimo (opcional): primeira opção, em destaque enquanto não há conta. No Kids não aparece.
            *(if (Kids.ativo()) emptyArray() else arrayOf<Linha>(
                Opcao("Conta Saimo", { ContaTela.resumo() }, destaque = !Conta.logado) { ContaTela.abrir(this) { redesenhar() } })),
        ) + (if (Kids.ativo()) emptyList() else listasAVista()) + Secao("Ajustes") + categorias().map { c -> Opcao(c.nome, { c.sobre }) { abrirCategoria(c) } }
    }

    /**
     * As listas à vista, logo na primeira tela: cada uma com o que trouxe (canais,
     * filmes, séries), tocar abre atualizar, desativar e remover. Antes ficavam num
     * painel escondido dentro de "Listas e conteúdo".
     */
    private fun listasAVista(): List<Linha> {
        val listas = MinhasListas.todas()
        return buildList {
            add(Secao("Minhas listas"))
            listas.forEach { l ->
                add(Opcao(l.nome, { (if (!l.ativa) "Desativada · " else "") + MinhasListasTela.detalheDe(l) }) {
                    MinhasListasTela.abrirLista(this@AjustesActivity, l, ::pedirArquivo) { redesenhar() }
                })
            }
            if (BuildConfig.FLAVOR != "celular") add(Opcao("Adicionar lista", { "Link M3U, usuário e senha, ou arquivo" }, destaque = listas.isEmpty()) {
                MinhasListasTela.mostrar(this@AjustesActivity, ::pedirArquivo) { redesenhar() }
            })
            if (!BuildConfig.LOJA) add(Opcao("Endereços das listas do Saimo", { Listas.resumo(this@AjustesActivity) }) {
                ListasDialogo.mostrar(this@AjustesActivity) { redesenhar() }
            })
            // No celular o filtro mora na engrenagem do On Demand.
            if (BuildConfig.FLAVOR != "celular") add(Opcao("O que mostrar no On Demand", { resumoOnDemand() }) { abrirCategoria(oQueMostrar()) })
        }
    }

    private fun resumoOnDemand(): String {
        val on = OnDemandFiltro.ligadas(this)
        val eventos = OnDemandFiltro.eventosVisiveis(this)
        return if (OnDemandFiltro.tudoLigadoComEventos(this)) "Tudo ligado"
        else if (on.isEmpty() && !eventos) "Nada ligado"
        else (on.map { getString(it.rotulo) } + listOfNotNull("Eventos".takeIf { eventos })).joinToString(", ")
    }

    /** Um grupo com as sete categorias do On Demand: o que fica desligado some até da busca. */
    private fun oQueMostrar() = Categoria("O que mostrar no On Demand", "Filmes, séries, novelinhas, eventos… o que ficar desligado some de tudo, até da busca", ::marcarOnDemand)

    private fun marcarOnDemand(): List<Linha> = OnDemandFiltro.Cat.values().map { cat ->
        Opcao(getString(cat.rotulo), { simNao(OnDemandFiltro.visivel(this, cat)) }) {
            OnDemandFiltro.definir(this, cat, !OnDemandFiltro.visivel(this, cat)); redesenhar()
        }
    } + Opcao("Eventos (jogos ao vivo)", { simNao(OnDemandFiltro.eventosVisiveis(this)) }) {
        OnDemandFiltro.definirEventos(this, !OnDemandFiltro.eventosVisiveis(this)); redesenhar()
    } + Opcao("Ligar todas", { "" }) {
        OnDemandFiltro.Cat.values().forEach { OnDemandFiltro.definir(this, it, true) }; OnDemandFiltro.definirEventos(this, true); redesenhar()
    }

    private fun abrirCategoria(c: Categoria) {
        posicaoDaCategoria = lista.focusedChild?.let { lista.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION
        aberta = c
        adaptador.linhas = linhas()
        lista.scrollToPosition(0)
        focarQuandoPronto { lista.findViewHolderForAdapterPosition(1)?.itemView }
    }

    private fun fecharCategoria() {
        aberta = null
        adaptador.linhas = linhas()
        val alvo = posicaoDaCategoria.takeIf { it != RecyclerView.NO_POSITION } ?: 0
        lista.scrollToPosition(alvo)
        focarQuandoPronto { lista.findViewHolderForAdapterPosition(alvo)?.itemView }
    }

    private fun categorias(): List<Categoria> = listOfNotNull(
        Categoria(getString(R.string.ajustes_reproducao), "Versão, próximo episódio, qualidade e atraso", ::reproducao),
        Categoria("Legendas", "Tamanho, cor, posição e fundo", ::legendas),
        Categoria("Aparência e acessibilidade", "Tamanho do texto, negrito, foco reforçado e brilho", ::aparencia),
        *(if (BuildConfig.LOJA) emptyArray() else arrayOf(Categoria("Addons e avisos", "Addons Stremio, Debrid e séries com episódio novo", ::conteudo))),
        Categoria(getString(R.string.ajustes_geral), "Perfis, abrir em, timer, celular e estatísticas", ::geral),
        Categoria(getString(R.string.ajustes_sistema), "Atualização, recarregar e dados de uso", ::sistema),
        if (Kids.ativo()) null else Categoria("Controle parental", "Conteúdo adulto e senha", ::controleParental),
    )

    private fun reproducao(): List<Linha> = listOf(
        Opcao(getString(R.string.ajustes_versao), { Titulos.rotulo(Preferencias.versao) }) {
            escolher(getString(R.string.ajustes_versao), listOf("dub", "leg"), Preferencias.versao,
                { Titulos.rotulo(it) }) { Preferencias.versao = it }
        },
        Opcao(getString(R.string.ajustes_proximo), { simNao(Preferencias.proximoAutomatico) }) {
            Preferencias.proximoAutomatico = !Preferencias.proximoAutomatico; redesenhar()
        },
        Opcao(getString(R.string.ajustes_pular), { simNao(Preferencias.pularAutomatico) }) {
            Preferencias.pularAutomatico = !Preferencias.pularAutomatico; redesenhar()
        },
        Opcao(getString(R.string.ajustes_economia), { simNao(Preferencias.economia) }) {
            Preferencias.economia = !Preferencias.economia; redesenhar()
        },
        Opcao(getString(R.string.ajustes_audio_inteligente), { simNao(Preferencias.audioInteligente) }) {
            Preferencias.audioInteligente = !Preferencias.audioInteligente
            AudioInteligente.atualizarTodos()
            redesenhar()
        },
        Opcao("Zero Delay (Menor Atraso)", { rotuloZeroDelay(Preferencias.zeroDelay) }) {
            escolher(
                "Zero Delay (Menor Atraso)",
                listOf("off", "equilibrado", "agressivo"),
                Preferencias.zeroDelay,
                { rotuloZeroDelay(it) }
            ) { Preferencias.zeroDelay = it }
        },
    ) + if (CorDoVideo.soSdr) emptyList() else listOf(
        Opcao(getString(R.string.ajustes_upscaling), { rotuloUpscaling(Preferencias.upscaling) }) {
            escolher(
                getString(R.string.ajustes_upscaling),
                Upscaling.modos,
                Preferencias.upscaling,
                { rotuloUpscaling(it) }
            ) { Preferencias.upscaling = it }
        },
    )

    private fun legendas(): List<Linha> = listOf(
        Opcao(getString(R.string.player_tamanho_legenda),
            { resources.getStringArray(R.array.tamanhos_legenda)[Preferencias.legenda.coerceIn(0, 3)] }) {
            val nomes = resources.getStringArray(R.array.tamanhos_legenda)
            escolher(getString(R.string.player_tamanho_legenda), nomes.indices.toList(), Preferencias.legenda,
                { nomes[it] }) { Preferencias.legenda = it }
        },
        Opcao("Cor da legenda", { listOf("Branca", "Amarela", "Ciano", "Verde")[Preferencias.legendaCor] }) {
            Preferencias.legendaCor = (Preferencias.legendaCor + 1) % 4; redesenhar()
        },
        Opcao("Posição da legenda", { listOf("Baixa", "Média", "Alta")[Preferencias.legendaPosicao] }) {
            Preferencias.legendaPosicao = (Preferencias.legendaPosicao + 1) % 3; redesenhar()
        },
        Opcao(getString(R.string.ajustes_legenda_fundo), { simNao(Preferencias.legendaFundo) }) {
            Preferencias.legendaFundo = !Preferencias.legendaFundo; redesenhar()
        },
    )

    private fun aparencia(): List<Linha> = listOf(
        Opcao("Acessibilidade", {
            val e = TamanhoDaTela.atual(this)
            listOfNotNull(TamanhoDaTela.nomes[e.nivel], "negrito".takeIf { e.negrito }, "foco reforçado".takeIf { e.focoForte })
                .joinToString(" · ") + "  ·  com prévia antes de aplicar"
        }) { AcessibilidadeActivity.abrir(this) },
        Opcao(getString(R.string.ajustes_brilho), { "${Camada.brilho}%" }) {
            // Em 0 a tela fica preta; qualquer botão traz o brilho de volta devagar.
            escolher(getString(R.string.ajustes_brilho), (100 downTo 0 step 10).toList(), Camada.brilho,
                { if (it == 0) "0% (tela apagada: qualquer botão volta)" else if (it == 100) "100% (normal)" else "$it%" }) {
                Camada.brilho = it
            }
        },
    )

    private fun conteudo(): List<Linha> = listOf(
        Opcao(getString(R.string.ajustes_addons), { AddonsStore.resumo() }) {
            AddonsTela.abrir(this)
        },
        Opcao("Séries favoritas com episódio novo", { NovosEpisodios.resumo(this) }) { NovosEpisodios.dispensarTodos(this); redesenhar() },
    )

    private fun geral(): List<Linha> = listOf(
        // Perfis: cada um com os seus favoritos, onde parou e recentes.
        Opcao("Perfis", {
            val n = Perfis.todos().size
            if (n == 1) "Só um perfil. Criar, editar e escolher avatares" else "${Perfis.ativo().nome} · $n perfis"
        }) {
            PerfisActivity.abrir(this, gerenciar = true)
        },
        Opcao(getString(R.string.ajustes_abrir_em), {
            getString(if (Preferencias.abrirEm == "canal") R.string.ajustes_abrir_canal else R.string.ajustes_abrir_inicio)
        }) {
            escolher(getString(R.string.ajustes_abrir_em), listOf("inicio", "canal"), Preferencias.abrirEm,
                { getString(if (it == "canal") R.string.ajustes_abrir_canal else R.string.ajustes_abrir_inicio) }) {
                Preferencias.abrirEm = it
            }
        },
        Opcao(getString(R.string.ajustes_timer), {
            if (TimerDeSono.ativo) getString(R.string.ajustes_timer_em, TimerDeSono.restanteMin())
            else getString(R.string.ajustes_desligado)
        }) {
            escolher(getString(R.string.ajustes_timer), listOf(0, 30, 60, 90, 120, 180), -1,
                { if (it == 0) getString(R.string.ajustes_desligado) else getString(R.string.ajustes_minutos, it) }) {
                TimerDeSono.ligar(it)
            }
        },
        Opcao(getString(R.string.ajustes_connect), { getString(R.string.ajustes_connect_n, Connect.quantosAutorizados()) }) {
            Painel.mostrar(this, getString(R.string.ajustes_connect), listOf(
                Painel.Item("Endereço e PIN", "${Connect.obterIpLocal()} · PIN ${Connect.pinAtual}") {},
                Painel.Item("Conexão na rede local", if (Connect.ehAutoAprovarAtivo(this)) "Direta (recomendado)" else "Exigir PIN", fecha = false) {
                    Connect.definirAutoAprovar(this, !Connect.ehAutoAprovarAtivo(this))
                    redesenhar()
                },
                Painel.Item(getString(R.string.ajustes_connect_esquecer)) {
                    Connect.esquecerTodos(this)
                    Toast.makeText(this, R.string.ajustes_connect_esquecido, Toast.LENGTH_LONG).show()
                    redesenhar()
                }
            ))
        },
        Opcao("Canais regionais", { CanaisRegionais.modo(this).titulo }) {
            CanaisRegionais.abrir(this) { redesenhar() }
        },
        Opcao("Guias e listas editadas", { "${PersonalizadoNaConta.epgs().size} guias · ${PersonalizadoNaConta.editadas().size} listas" }) {
            GuiasEListasTela.abrir(this) { redesenhar() }
        },
        Opcao("Estatísticas", { Estatisticas.texto(this) }) { },
    )

    private fun sistema(): List<Linha> = listOf(
        if (BuildConfig.LOJA) Opcao(getString(R.string.ajustes_atualizar), { "v${BuildConfig.VERSION_NAME}" }) { } else Opcao(getString(R.string.ajustes_atualizar), { "v${BuildConfig.VERSION_NAME}" }) { procurarVersao() },
        Opcao(getString(R.string.ajustes_recarregar), { getString(R.string.ajustes_recarregar_dica) }) { recarregar() },
        Opcao(getString(R.string.ajustes_telemetria), { simNao(Preferencias.telemetria) }) {
            Preferencias.telemetria = !Preferencias.telemetria; redesenhar()
        },
    )

    /** Controle parental: no fim, separado e discreto. No perfil Kids não aparece. */
    private fun controleParental(): List<Linha> {
        if (Kids.ativo()) return emptyList()
        return listOf(
            Opcao("Conteúdo adulto", { if (Unlock.unlocked) "Liberado (OK bloqueia)" else "Bloqueado" }) {
                if (Unlock.unlocked) { Unlock.bloquear(); redesenhar(); return@Opcao }
                val dica = "Digite a senha do controle parental."
                CaixaDeCodigo.pedir(this, "Controle parental", dica, listOf("Senha"), { v ->
                    if (Unlock.liberar(this, v[0])) { redesenhar(); null } else "Senha errada."
                })
            },
            Opcao("Trocar a senha", { if (Parental.ehPadrao(this)) "Ainda com a senha de fábrica" else "Senha própria" }) {
                CaixaDeCodigo.pedir(this, "Controle parental", "Digite a senha atual e a nova (4 números).",
                    listOf("Senha atual", "Senha nova"), { v ->
                        when {
                            !Parental.conferir(this, v[0]) -> "Senha atual errada."
                            !Parental.trocar(this, v[0], v[1]) -> "A senha nova tem 4 números."
                            else -> { redesenhar(); null }
                        }
                    })
            },
        )
    }

    private fun <T> escolher(titulo: String, valores: List<T>, atual: T, nome: (T) -> String, aoEscolher: (T) -> Unit) {
        Painel.mostrar(this, titulo, valores.map { v ->
            Painel.Item(nome(v), marcado = v == atual) { aoEscolher(v); redesenhar() }
        })
    }

    /** Linha que tinha o foco: depois de trocar um valor, ele volta para ela. */
    private var posicaoEmFoco = RecyclerView.NO_POSITION

    // Sem isto o foco caía no "Buscar" do topo depois de cada OK: a lista
    // recriava as linhas e a que estava focada sumia.
    private fun redesenhar() {
        val antes = lista.focusedChild?.let { lista.getChildAdapterPosition(it) }
            ?.takeIf { it != RecyclerView.NO_POSITION } ?: posicaoEmFoco
        adaptador.notifyDataSetChanged()
        if (antes != RecyclerView.NO_POSITION) {
            lista.post { lista.findViewHolderForAdapterPosition(antes)?.itemView?.requestFocus() }
        }
    }

    private fun procurarVersao() {
        lifecycleScope.launch(semDerrubar) {
            val versao = Atualizacao.procurar(this@AjustesActivity, manual = true)
            if (versao == null) {
                Toast.makeText(this@AjustesActivity, R.string.ajustes_em_dia, Toast.LENGTH_LONG).show()
            } else {
                atualizacao.ofertar()
            }
        }
    }

    /** Apaga o catálogo e as capas guardadas: a próxima abertura baixa tudo de novo. */
    private fun recarregar() {
        lifecycleScope.launch(semDerrubar) {
            withContext(Dispatchers.IO) {
                File(filesDir, "vod").deleteRecursively()
                runCatching { coil3.SingletonImageLoader.get(this@AjustesActivity).diskCache?.clear() }
                Remote.refresh(this@AjustesActivity, forcar = true)
            }
            runCatching { coil3.SingletonImageLoader.get(this@AjustesActivity).memoryCache?.clear() }
            Toast.makeText(this@AjustesActivity, R.string.ajustes_recarregado, Toast.LENGTH_LONG).show()
        }
    }

    private inner class Adaptador : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var linhas: List<Linha> = emptyList()
            set(v) { field = v; notifyDataSetChanged() }

        // Ids estáveis: ao redesenhar, a mesma linha continua sendo a mesma
        // vista, e o foco do controle não se perde.
        init { setHasStableIds(true) }

        override fun getItemId(position: Int) = position.toLong()

        override fun getItemViewType(position: Int) = if (linhas[position] is Secao) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val layout = if (viewType == 0) R.layout.item_ajuste_secao else R.layout.item_painel
            val vista = LayoutInflater.from(parent.context).inflate(layout, parent, false)
            return object : RecyclerView.ViewHolder(vista) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val linha = linhas[position]) {
                is Secao -> (holder.itemView as TextView).text = linha.nome
                is Opcao -> {
                    holder.itemView.findViewById<TextView>(R.id.itemTexto).text = linha.nome
                    holder.itemView.findViewById<TextView>(R.id.itemDetalhe).apply {
                        text = linha.valor(); visibility = View.VISIBLE
                    }
                    holder.itemView.setOnClickListener { linha.acao() }
                    holder.itemView.foreground = if (linha.destaque) android.graphics.drawable.GradientDrawable().apply {
                        setColor(0x00000000); setStroke(4, 0xFF2DD4BF.toInt()); cornerRadius = 16f
                    } else null
                    holder.itemView.setOnFocusChangeListener { _, tem ->
                        if (tem) posicaoEmFoco = holder.bindingAdapterPosition
                    }
                }
            }
        }

        override fun getItemCount() = linhas.size
    }
}
