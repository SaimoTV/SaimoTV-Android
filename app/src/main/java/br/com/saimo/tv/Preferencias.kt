package br.com.saimo.tv

import android.content.Context
import android.content.SharedPreferences

/**
 * O que a pessoa escolheu na tela de Ajustes.
 *
 * Tudo aqui tem um padrão que serve à maioria — quem nunca abrir os Ajustes
 * não perde nada. Os valores ficam num arquivo só para a tela de Ajustes e o
 * resto do app lerem a mesma coisa sem combinar nomes em dois lugares.
 */
object Preferencias {

    private const val ARQUIVO = "ajustes"

    private lateinit var prefs: SharedPreferences

    fun estaPronta() = ::prefs.isInitialized

    fun inteiro(chave: String, padrao: Int) = prefs.getInt(chave, padrao)
    fun definirInteiro(chave: String, valor: Int) = prefs.edit().putInt(chave, valor).apply()

    private lateinit var app: Context

    fun iniciar(context: Context) {
        app = context.applicationContext
        prefs = context.applicationContext.getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE)
    }

    /** "dub" ou "leg": qual versão tocar primeiro quando o título tem as duas. */
    var versao: String
        get() = prefs.getString("versao", "dub") ?: "dub"
        set(valor) = prefs.edit().putString("versao", valor).apply()

    /** Próximo episódio começa sozinho depois da contagem. */
    var proximoAutomatico: Boolean
        get() = prefs.getBoolean("proximo", true)
        set(valor) = prefs.edit().putBoolean("proximo", valor).apply()

    /** Abertura e recapitulação puladas sem perguntar. */
    var pularAutomatico: Boolean
        get() = prefs.getBoolean("pular", false)
        set(valor) = prefs.edit().putBoolean("pular", valor).apply()

    /** Tamanho da legenda: 0 pequena, 1 média, 2 grande, 3 enorme. */
    var legenda: Int
        get() = prefs.getInt("legenda", 1)
        set(valor) = prefs.edit().putInt("legenda", valor).apply()

    /** Fundo escuro atrás da legenda, para ler em cima de cena clara. */
    var legendaFundo: Boolean
        get() = prefs.getBoolean("legendaFundo", true)
        set(valor) = prefs.edit().putBoolean("legendaFundo", valor).apply()

    /** Cor da legenda: 0 branca, 1 amarela, 2 ciano, 3 verde. */
    var legendaCor: Int
        get() = prefs.getInt("legendaCor", 0).coerceIn(0, 3)
        set(valor) = prefs.edit().putInt("legendaCor", valor).apply()

    /** Posição da legenda: 0 baixa, 1 média, 2 alta. */
    var legendaPosicao: Int
        get() = prefs.getInt("legendaPosicao", 0).coerceIn(0, 2)
        set(valor) = prefs.edit().putInt("legendaPosicao", valor).apply()

    /** Idioma da legenda escolhido da última vez ("" = sem legenda). */
    var legendaIdioma: String
        get() = prefs.getString("legendaIdioma", "") ?: ""
        set(valor) = prefs.edit().putString("legendaIdioma", valor).apply()

    /** Idioma da legenda do OpenSubtitles escolhido da última vez ("pob", "eng"…; "" = nenhum). */
    var legendaExterna: String
        get() = prefs.getString("legendaExterna", "") ?: ""
        set(valor) = prefs.edit().putString("legendaExterna", valor).apply()

    /** Qualidade limitada para economizar internet. */
    var economia: Boolean
        get() = prefs.getBoolean("economia", false)
        set(valor) = prefs.edit().putBoolean("economia", valor).apply()

    /** Áudio Inteligente: normaliza dinamicamente o volume entre diferentes fontes e canais. */
    var audioInteligente: Boolean
        get() = prefs.getBoolean("audioInteligente", true)
        set(valor) = prefs.edit().putBoolean("audioInteligente", valor).apply()

    /** Zero Delay: "off" (padrão), "equilibrado" (baixo atraso inteligente) ou "agressivo" (ultra tempo real). */
    var zeroDelay: String
        get() {
            // 3.5.7: vem desligado; quem estava com ele ligado volta ao desligado uma vez.
            if (!prefs.getBoolean("zeroDelayOffV1", false)) {
                prefs.edit().putBoolean("zeroDelayOffV1", true).putString("zeroDelay", "off").apply()
            }
            return prefs.getString("zeroDelay", "off") ?: "off"
        }
        set(valor) = prefs.edit().putString("zeroDelay", valor).apply()

    /** Super Resolução (Upscaling): "off" (padrão), "hd" (HD -> Full HD) ou "4k" (Full HD -> 4K). */
    var upscaling: String
        get() = prefs.getString("upscaling", "off") ?: "off"
        set(valor) = prefs.edit().putString("upscaling", valor).apply()

    /** Onde o app abre: "inicio" ou "canal" (o último canal assistido). */
    var abrirEm: String
        get() = prefs.getString("abrirEm", "inicio") ?: "inicio"
        set(valor) = prefs.edit().putString("abrirEm", valor).apply()

    /** Mandar o uso anônimo ao painel. */
    var telemetria: Boolean
        get() = prefs.getBoolean("telemetria", true)
        set(valor) = prefs.edit().putBoolean("telemetria", valor).apply()

    /** Nome do último canal assistido, para voltar nele. */
    /** Último canal, canal anterior e buscas são de cada perfil (o principal segue nos ajustes). */
    private val doPerfil: SharedPreferences get() = Perfis.prefs(app, ARQUIVO)

    var ultimoCanal: String?
        get() = doPerfil.getString("ultimoCanal", null)
        set(valor) = doPerfil.edit().putString("ultimoCanal", valor).apply()

    /** Canal assistido antes do atual, para a tecla de canal anterior. */
    var canalAnterior: String?
        get() = doPerfil.getString("canalAnterior", null)
        set(valor) = doPerfil.edit().putString("canalAnterior", valor).apply()

    /** Buscas feitas, da mais recente para a mais antiga. */
    var historicoBusca: List<String>
        get() = doPerfil.getString("historico", "").orEmpty().split("\n").filter { it.isNotBlank() }
        set(valor) = doPerfil.edit().putString("historico", valor.take(12).joinToString("\n")).apply()

    fun lembrarBusca(termo: String) {
        val limpo = termo.trim()
        if (limpo.length < 2) return
        historicoBusca = listOf(limpo) + historicoBusca.filterNot { it.equals(limpo, ignoreCase = true) }
    }

    /** ID curto do aparelho, para suporte: o mesmo que a telemetria usa. */
    fun idCurto(context: Context): String =
        context.getSharedPreferences("telemetria", Context.MODE_PRIVATE)
            .getString("id", null)?.take(8)?.uppercase() ?: "—"
}
