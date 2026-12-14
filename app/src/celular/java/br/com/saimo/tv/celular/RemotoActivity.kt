package br.com.saimo.tv.celular

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.R
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Saimo Connect no celular, com o visual e tudo o que o app antigo fazia:
 * - achar a TV (TV Box, Mac, Windows e também Samsung e LG), parear pelo código;
 * - controle: o canal no ar (logo, programa, multi tela, áudio), fonte, áudio e
 *   legenda, favorito, canal anterior, timer, brilho, ir para; setas e OK,
 *   voltar/início/menu/escrever, volume e canal, números, busca ao vivo;
 * - filme ou série na TV: a tela vira o controle do filme (capa, barra que anda
 *   sozinha, ±10 e ±30 s, episódios, próximo, ouvir aqui);
 * - o som da TV no fone (tela 1, 2 ou as duas, alto-falantes da TV, atraso do
 *   fone com ajuste fino e saltos) e o que sincronizar com cada TV.
 */
@UnstableApi
class RemotoActivity : AppCompatActivity(), ConnectCliente.Ouvinte {

    private enum class Pagina { CONTROLE, NUMEROS, AUDIO }
    private enum class Painel { FONTES, FAIXAS, TIMER, BRILHO, TELAS }

    private lateinit var corpo: LinearLayout
    private lateinit var rolagem: ScrollView
    private var pagina = Pagina.CONTROLE
    private var painel: Painel? = null
    private var digitado = ""
    private var escrevendo = false
    private var dicaTexto: String? = null
    private var setasNoFilme = false
    private var episodiosAbertos = false
    private var manualAberto = false
    private var temporadaAberta = 0
    private var episodios: JSONArray? = null
    private var buscaAoVivo: EditText? = null
    /** Arrastando uma barra: o estado que chega não refaz a tela. */
    private var arrastando = false

    // O filme anda entre um aviso da TV e outro: a barra segue sozinha.
    private var filmePos = 0L
    private var filmeDur = 0L
    private var filmeEm = 0L
    private var filmeTocando = false
    private var barraFilme: SeekBar? = null
    private var tempoFilme: TextView? = null
    private var restoFilme: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConnectCliente.iniciar(this)
        // Gaveta: uma folha que sobe sobre o app (como o ConnectSheet do app antigo). Tocar fora ou arrastar para baixo fecha.
        val fora = FrameLayout(this).apply { setOnClickListener { finish() } }
        val altura = (resources.displayMetrics.heightPixels * 0.93f).toInt()
        val folha = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                val r = dp(26).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                colors = intArrayOf(0xFF0F1622.toInt(), 0xFF0B0E14.toInt()); orientation = GradientDrawable.Orientation.TOP_BOTTOM
                setStroke(dp(1), Ui.BORDA)
            }
            isClickable = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(folha) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()); v.setPadding(0, 0, 0, b.bottom); insets
        }
        // A alça: arrastar para baixo fecha.
        val alca = FrameLayout(this).apply {
            addView(View(context).apply { background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(0x55FFFFFF) } },
                FrameLayout.LayoutParams(dp(44), dp(5), Gravity.CENTER))
            var y0 = 0f
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { y0 = e.rawY; true }
                    android.view.MotionEvent.ACTION_MOVE -> { folha.translationY = (e.rawY - y0).coerceAtLeast(0f); true }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        if (folha.translationY > dp(110)) finish() else folha.animate().translationY(0f).setDuration(160).start(); true
                    }
                    else -> false
                }
            }
        }
        folha.addView(alca, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26)))
        corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(0), dp(16), dp(28)) }
        rolagem = ScrollView(this).apply { addView(corpo); isVerticalScrollBarEnabled = false }
        folha.addView(rolagem, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        fora.addView(folha, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, altura, Gravity.BOTTOM))
        setContentView(fora)
        pedirPermissaoDeRede()
        if (ConnectCliente.encontradas.isEmpty() && !ConnectCliente.conectado) ConnectCliente.procurar()
    }

    override fun onResume() { super.onResume(); ConnectCliente.assinar(this); montar(); relogio.run() }
    override fun onPause() { super.onPause(); ConnectCliente.cancelar(this); rolagem.removeCallbacks(relogio) }

    /** A cada meio segundo: a barra do filme e os números da sincronia do som (só eles). */
    private var rotuloTocandoEm: TextView? = null
    private var rotuloBuffer: TextView? = null
    private var rotuloDiferenca: TextView? = null
    private val relogio = object : Runnable {
        override fun run() {
            atualizarFilme()
            atualizarSincronia()
            rolagem.removeCallbacks(this)
            rolagem.postDelayed(this, 500)
        }
    }

    private fun mudarTexto(v: TextView?, t: String) { if (v != null && v.text.toString() != t) v.text = t }

    private fun atualizarFilme() {
        if (arrastando || filmeDur <= 0) return
        val pos = posicaoDoFilme()
        barraFilme?.let { val p = (pos * 1000 / filmeDur).toInt(); if (it.progress != p) it.progress = p }
        mudarTexto(tempoFilme, tempo(pos))
        mudarTexto(restoFilme, "-" + tempo(filmeDur - pos))
    }

    private fun posicaoDoFilme(): Long {
        val andou = if (filmeTocando) SystemClock.elapsedRealtime() - filmeEm else 0
        return (filmePos + andou).coerceIn(0, filmeDur.coerceAtLeast(1))
    }

    private fun atualizarSincronia() {
        val buffer = SomDaTv.bufferDaTv() ?: 12_000L
        mudarTexto(rotuloBuffer, getString(R.string.celular_cx_atras, "%.1f".format(buffer / 1000.0)))
        mudarTexto(rotuloTocandoEm, getString(R.string.celular_cx_atras, "%.1f".format((buffer + SomDaTv.atrasoFone(this)).coerceAtLeast(500) / 1000.0)))
        mudarTexto(rotuloDiferenca, SomDaTv.ultimaDiferenca?.let { if (kotlin.math.abs(it) < 60) getString(R.string.celular_cx_juntos) else getString(R.string.celular_cx_acertando, it) }
            ?: getString(if (SomDaTv.semRegua) R.string.celular_cx_manual_so else R.string.celular_cx_medindo))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pagina != Pagina.CONTROLE) { pagina = Pagina.CONTROLE; montar() } else super.onBackPressed()
    }

    // ---------- avisos do Connect ----------

    override fun aoMudar() {
        // Digitando na busca ao vivo: não refaz a tela (o teclado fecharia).
        if (buscaAoVivo?.hasFocus() == true && ConnectCliente.estado?.optString("screen") == "search") return
        if (arrastando) return
        // Filme no ar: a TV avisa a posição de tempos em tempos. Se só ela mudou,
        // anda a barra sem refazer a tela (refazer no meio de um toque o perdia).
        val e = ConnectCliente.estado
        val assinatura = e?.let { copia -> JSONObject(copia.toString()).also { j -> j.optJSONObject("vod")?.apply { remove("pos"); remove("dur") } }.toString() }
        if (pagina == Pagina.CONTROLE && assinatura != null && assinatura == ultimaAssinatura && e.optString("mode") == "vod") {
            e.optJSONObject("vod")?.let { v -> filmePos = v.optLong("pos"); filmeDur = v.optLong("dur"); filmeEm = SystemClock.elapsedRealtime() }
            atualizarFilme(); return
        }
        ultimaAssinatura = assinatura
        montar()
    }
    private var ultimaAssinatura: String? = null

    override fun aoPedirTexto(dica: String, valor: String) { dicaTexto = dica; escrevendo = true; pagina = Pagina.CONTROLE; montar() }
    override fun aoTerminarTexto() { dicaTexto = null; escrevendo = false; montar() }
    override fun aoChegarEpisodios(temporada: Int, lista: JSONArray) { temporadaAberta = temporada; episodios = lista; montar() }

    override fun aoFalhar(motivo: String) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.celular_connect_falhou_titulo).setMessage(motivo)
            .setPositiveButton(android.R.string.ok, null).show()
    }

    // ---------- montagem ----------

    private fun montar() {
        val y = rolagem.scrollY
        corpo.removeAllViews()
        buscaAoVivo = null
        rotuloTocandoEm = null; rotuloBuffer = null; rotuloDiferenca = null
        barraFilme = null; tempoFilme = null; restoFilme = null
        when (ConnectCliente.situacao) {
            ConnectCliente.Situacao.CONECTADO -> {
                cabecalhoConectado()
                when (pagina) {
                    Pagina.CONTROLE -> paginaControle()
                    Pagina.NUMEROS -> paginaNumeros()
                    Pagina.AUDIO -> paginaAudio()
                }
                ConnectCliente.perguntarSincronia?.let { perguntarSincronia(it) }
            }
            ConnectCliente.Situacao.PEDINDO_CODIGO -> { cabecalhoSolto(); paginaCodigo() }
            else -> { cabecalhoSolto(); paginaBusca() }
        }
        rolagem.post { rolagem.scrollTo(0, y) }
    }

    private fun cabecalhoSolto() {
        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            setPadding(0, dp(6), 0, dp(4))
            addView(icone(R.drawable.ic_arrow_back, getString(R.string.celular_voltar), 40) { finish() })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0)
                addView(linha(Gravity.CENTER_VERTICAL).apply {
                    addView(img(R.drawable.ic_cast, Ui.ACENTO), LinearLayout.LayoutParams(dp(26), dp(26)))
                    addView(texto(22f, negrito = true).apply { text = getString(R.string.celular_connect_titulo_saimo); setPadding(dp(8), 0, 0, 0) })
                })
                addView(texto(13f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_cx_sub); setPadding(0, dp(2), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
    }

    private fun cabecalhoConectado() {
        val tv = ConnectCliente.tv ?: return
        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            setPadding(0, dp(6), 0, dp(12))
            if (pagina != Pagina.CONTROLE) addView(icone(R.drawable.ic_arrow_back, getString(R.string.celular_voltar), 40) { pagina = Pagina.CONTROLE; montar() })
            else addView(img(R.drawable.ic_remote, Ui.ACENTO), LinearLayout.LayoutParams(dp(28), dp(28)))
            addView(texto(18f, negrito = true).apply {
                text = tv.nome; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(10), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(linha(Gravity.CENTER_VERTICAL).apply {
                background = Ui.fundo(0x1A10B981, 14f, context, 0x6610B981)
                setPadding(dp(10), dp(4), dp(12), dp(4))
                addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.VERDE) } }, LinearLayout.LayoutParams(dp(7), dp(7)))
                addView(texto(12f, 0xFF34D399.toInt(), negrito = true).apply { text = getString(R.string.celular_connect_conectado); setPadding(dp(6), 0, 0, 0) })
            })
            addView(icone(R.drawable.ic_close, getString(R.string.celular_connect_desconectar), 40, fundo = false) { confirmarDesconectar() },
                LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(6) })
        })
    }

    // ---------- achar a TV ----------

    private fun paginaBusca() {
        val conectando = ConnectCliente.situacao == ConnectCliente.Situacao.CONECTANDO
        if (conectando) {
            corpo.addView(cartao(borda = Ui.ACENTO).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(ProgressBar(context).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO_CLARO) }, LinearLayout.LayoutParams(dp(26), dp(26)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
                    addView(texto(15f, negrito = true).apply { text = getString(R.string.celular_connect_conectando_a, ConnectCliente.tv?.nome ?: "TV") })
                    addView(texto(12f, Ui.SECUNDARIO).apply {
                        text = getString(if (ConnectCliente.tv?.marca.let { it != null && it != TvReversa.Marca.VEGA }) R.string.celular_connect_abrindo_na_tv else R.string.celular_connect_estabelecendo)
                    })
                })
            })
        }
        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            setPadding(0, dp(20), 0, dp(2))
            addView(texto(18f, negrito = true).apply { text = getString(R.string.celular_cx_aparelhos) }, LinearLayout.LayoutParams(0, -2, 1f))
            if (ConnectCliente.procurando) addView(ProgressBar(context).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO_CLARO) }, LinearLayout.LayoutParams(dp(18), dp(18)))
            else addView(texto(15f, Ui.ACENTO_CLARO, negrito = true).apply {
                text = getString(R.string.celular_cx_buscar)
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_refresh, 0, 0, 0); compoundDrawableTintList = Ui.tingir(Ui.ACENTO_CLARO); compoundDrawablePadding = dp(6)
                setPadding(dp(8), dp(6), dp(4), dp(6))
                Ui.tocavel(this); setOnClickListener { ConnectCliente.procurar() }
            })
        })
        val tvs = ConnectCliente.encontradas.values.toList()
        tvs.forEach { tv ->
            corpo.addView(cartao(borda = 0x664FE3D0, aoTocar = { ConnectCliente.conectar(tv) }).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(FrameLayout(context).apply {
                    background = Ui.fundo(Ui.ACENTO_SUAVE, 12f, context)
                    addView(img(if (tv.marca != null) R.drawable.ic_tv else R.drawable.ic_tv, Ui.ACENTO_CLARO), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0)
                    addView(texto(16f, negrito = true).apply { text = tv.nome; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                    addView(texto(12f, Ui.SECUNDARIO).apply {
                        text = listOfNotNull("IP: " + tv.ip, tv.versao.ifBlank { null }?.let { "v$it" },
                            tv.marca?.takeIf { it != TvReversa.Marca.VEGA }?.let { getString(R.string.celular_connect_marca_abre) }).joinToString(" · ")
                        setPadding(0, dp(3), 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(img(R.drawable.ic_chevron_right, Ui.SECUNDARIO), LinearLayout.LayoutParams(dp(22), dp(22)))
            })
        }
        if (tvs.isEmpty()) corpo.addView(cartao().apply {
            gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(18), dp(22), dp(18), dp(18))
            addView(img(R.drawable.ic_tv_off, Ui.FRACO), LinearLayout.LayoutParams(dp(46), dp(46)))
            addView(texto(17f, negrito = true).apply { text = getString(R.string.celular_cx_nenhuma); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(4)) })
            addView(texto(14f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_cx_nenhuma_d); gravity = Gravity.CENTER })
            addView(aviso(R.drawable.ic_info, getString(R.string.celular_connect_requisito_titulo),
                listOf(R.string.celular_connect_req_1, R.string.celular_connect_req_2, R.string.celular_connect_req_3).joinToString("\n") { "• " + getString(it) }),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        })

        corpo.addView(texto(14f, Ui.SECUNDARIO).apply {
            text = getString(if (manualAberto) R.string.celular_cx_manual_ocultar else R.string.celular_cx_manual); gravity = Gravity.CENTER
            setCompoundDrawablesRelativeWithIntrinsicBounds(if (manualAberto) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, 0, 0, 0)
            compoundDrawableTintList = Ui.tingir(Ui.SECUNDARIO); compoundDrawablePadding = dp(6)
            setPadding(0, dp(22), 0, dp(10))
            Ui.tocavel(this); setOnClickListener { manualAberto = !manualAberto; montar() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        if (manualAberto || tvs.isEmpty() && !ConnectCliente.procurando) {
            val ip = campo(getString(R.string.celular_connect_ip_dica), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            val pin = campo(getString(R.string.celular_connect_pin_dica), InputType.TYPE_CLASS_NUMBER)
            corpo.addView(cartao().apply {
                addView(texto(14f, negrito = true).apply { text = getString(R.string.celular_connect_ip_rotulo) })
                addView(ip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                addView(texto(14f, negrito = true).apply { text = getString(R.string.celular_connect_pin_rotulo); setPadding(0, dp(14), 0, 0) })
                addView(pin, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                addView(botaoLargo(getString(R.string.celular_connect_conectar), R.drawable.ic_link, primario = true) {
                    val endereco = ip.text.toString().trim()
                    if (endereco.isEmpty()) return@botaoLargo
                    lifecycleScope.launch(semDerrubar) {
                        val tv = ConnectCliente.testarIp(endereco)
                        if (tv != null) ConnectCliente.conectar(tv, pin.text.toString().trim().ifBlank { null })
                        else Toast.makeText(this@RemotoActivity, R.string.celular_connect_nao_achou, Toast.LENGTH_LONG).show()
                    }
                })
            })
        }
    }

    private fun paginaCodigo() {
        corpo.addView(cartao(borda = Ui.ACENTO).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            addView(img(R.drawable.ic_info, Ui.ACENTO_CLARO), LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(texto(18f, negrito = true).apply { text = getString(R.string.celular_connect_confirmacao); gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(6)) })
            addView(texto(14f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_connect_codigo_dica); gravity = Gravity.CENTER })
            ConnectCliente.codigo?.let { c ->
                addView(texto(44f, Ui.ACENTO_CLARO, negrito = true).apply { text = c.chunked(1).joinToString(" "); gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0) })
            }
        })
        val pin = campo(getString(R.string.celular_connect_pin_dica), InputType.TYPE_CLASS_NUMBER)
        corpo.addView(cartao().apply {
            addView(texto(14f, negrito = true).apply { text = getString(R.string.celular_connect_pin_rotulo) })
            addView(pin, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(botaoLargo(getString(R.string.celular_connect_confirmar), R.drawable.ic_check, primario = true) {
                pin.text.toString().trim().takeIf { it.isNotEmpty() }?.let { ConnectCliente.confirmarCodigo(it) }
            })
        })
        corpo.addView(botaoLargo(getString(android.R.string.cancel), 0) { ConnectCliente.desconectar() })
    }

    // ---------- controle ----------

    private fun paginaControle() {
        val e = ConnectCliente.estado
        val modo = e?.optString("mode")
        val vod = e?.optJSONObject("vod")
        val emFilme = modo == "vod" && vod != null
        val aoVivo = modo == "live" || modo == "radio"
        val tela = ConnectCliente.telaAtual()

        if (emFilme) {
            controleDoFilme(e!!, vod!!)
            if (setasNoFilme) { barraDeNavegacao(e); discoDeSetas() }
        } else {
            if (aoVivo && tela != null) cartaoAoVivo(e!!, tela)
            extras(e, aoVivo)
            barraDeNavegacao(e)
            if (e?.optString("screen") == "search") caixaDeBusca(e)
            else if (escrevendo) caixaDeTexto()
            discoDeSetas()
            grupoDeBaixo(e, aoVivo)
        }
        cartaoSincronia()
    }

    /** O canal no ar: logo, nome e programa, multi tela e áudio. */
    private fun cartaoAoVivo(e: JSONObject, tela: JSONObject) {
        val multi = e.optBoolean("multi")
        val ouvindo = SomDaTv.telaAtual != null
        corpo.addView(cartao(fundo = Ui.CARTAO_FORTE, borda = 0x664FE3D0).apply {
            addView(linha(Gravity.CENTER_VERTICAL).apply {
                addView(logo(tela.optString("logo"), R.drawable.ic_live_tv, 60, 48))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
                    addView(texto(17f, negrito = true).apply {
                        text = listOf(tela.optInt("num").takeIf { it > 0 }?.toString(), tela.optString("channel")).filterNotNull().joinToString("  ")
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(texto(14f, Ui.SECUNDARIO).apply { text = tela.optString("program").ifBlank { getString(R.string.celular_connect_ao_vivo_min) }; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(selo(getString(if (e.optString("mode") == "radio") R.string.celular_connect_radio else R.string.celular_connect_ao_vivo), Ui.AO_VIVO))
            })
            addView(View(context).apply { setBackgroundColor(Ui.BORDA) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(10) })
            addView(linha().apply {
                addView(pilula(R.drawable.ic_multi_tela, getString(if (multi) R.string.celular_connect_tela_unica else R.string.celular_cx_multi_tela), multi) { ConnectCliente.multiTela(!multi) })
                addView(pilula(R.drawable.ic_headset, getString(if (ouvindo) R.string.celular_connect_ouvindo else R.string.celular_connect_audio), ouvindo, contorno = true) { pagina = Pagina.AUDIO; montar() })
            })
        })
    }

    /** Fonte, áudio e legenda, favorito, anterior, timer, brilho e "ir para": chips que abrem aqui mesmo. */
    private fun extras(e: JSONObject?, aoVivo: Boolean) {
        e ?: return
        val recursos = e.optJSONArray("recursos")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
            ?: setOf("fontes", "faixas", "favorito", "anterior", "timer", "telas")
        val fontes = e.optJSONArray("fontes")
        val faixas = e.optJSONObject("faixas")
        val fonteAtual = e.optInt("fonteAtual", 0).coerceAtLeast(0)
        val chips = mutableListOf<View>()
        if ("fontes" in recursos && fontes != null && fontes.length() > 1)
            chips += chipExtra(R.drawable.ic_layers, getString(R.string.celular_cx_fonte_de, fonteAtual + 1, fontes.length()), painel == Painel.FONTES, seta = true) { alternar(Painel.FONTES) }
        if ("faixas" in recursos && faixas != null && ((faixas.optJSONArray("audio")?.length() ?: 0) > 1 || (faixas.optJSONArray("legendas")?.length() ?: 0) > 0)) {
            val leg = faixas.optJSONArray("legendas")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optBoolean("ativa") } }
            val aud = faixas.optJSONArray("audio")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optBoolean("ativa") } }
            chips += chipExtra(R.drawable.ic_subtitles, leg?.let { getString(R.string.celular_cx_legenda_x, it.optString("rotulo")) } ?: aud?.optString("rotulo") ?: getString(R.string.celular_cx_audio_legenda),
                painel == Painel.FAIXAS, seta = true) { alternar(Painel.FAIXAS) }
        }
        if ("favorito" in recursos && aoVivo && e.has("favorito")) {
            val fav = e.optBoolean("favorito")
            chips += chipExtra(if (fav) R.drawable.ic_star else R.drawable.ic_star_outline, getString(if (fav) R.string.celular_cx_favorito else R.string.celular_cx_favoritar), destaque = fav) { ConnectCliente.favorito() }
        }
        if ("anterior" in recursos && aoVivo) chips += chipExtra(R.drawable.ic_history, getString(R.string.celular_cx_anterior)) { ConnectCliente.anterior() }
        val timer = e.optInt("timer")
        if ("timer" in recursos) chips += chipExtra(R.drawable.ic_bedtime, if (timer > 0) getString(R.string.celular_connect_timer_em, timer) else getString(R.string.celular_connect_timer),
            painel == Painel.TIMER, destaque = timer > 0, seta = true) { alternar(Painel.TIMER) }
        val brilho = e.optInt("brilho", 100)
        if ("brilho" in recursos) chips += chipExtra(R.drawable.ic_brightness, getString(R.string.celular_cx_brilho, brilho), painel == Painel.BRILHO, destaque = brilho < 100, seta = true) { alternar(Painel.BRILHO) }
        if ("telas" in recursos || e.optInt("versaoConnect") < 2) chips += chipExtra(R.drawable.ic_apps, getString(R.string.celular_cx_ir_para), painel == Painel.TELAS, seta = true) { alternar(Painel.TELAS) }
        if (chips.isEmpty()) return
        corpo.addView(FlowLayout(this, dp(8)).apply { chips.forEach { addView(it) } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        when (painel) {
            Painel.FONTES -> if (fontes != null) caixaDePainel(getString(R.string.celular_connect_escolha_fonte)) {
                for (i in 0 until fontes.length()) fontes.optJSONObject(i)?.let { f ->
                    addView(itemDeLista(f.optString("rotulo").ifBlank { getString(R.string.celular_cx_fonte_n, i + 1) }, f.optString("detalhe"), i == fonteAtual) { ConnectCliente.escolherFonte(i); painel = null })
                }
            }
            Painel.FAIXAS -> if (faixas != null) caixaDePainel(null) {
                val audio = faixas.optJSONArray("audio")
                if (audio != null && audio.length() > 1) {
                    addView(tituloDePainel(getString(R.string.celular_cx_audio)))
                    for (i in 0 until audio.length()) audio.optJSONObject(i)?.let { a -> addView(itemDeLista(a.optString("rotulo"), null, a.optBoolean("ativa")) { ConnectCliente.escolherFaixa("audio", i) }) }
                }
                val leg = faixas.optJSONArray("legendas")
                if (leg != null && leg.length() > 0) {
                    addView(tituloDePainel(getString(R.string.celular_cx_legenda)).apply { if (audio != null && audio.length() > 1) setPadding(0, dp(12), 0, dp(6)) })
                    addView(itemDeLista(getString(R.string.celular_connect_sem_legenda), null, faixas.optBoolean("semLegenda")) { ConnectCliente.escolherFaixa("legenda", -1) })
                    for (i in 0 until leg.length()) leg.optJSONObject(i)?.let { l -> addView(itemDeLista(l.optString("rotulo"), null, l.optBoolean("ativa")) { ConnectCliente.escolherFaixa("legenda", i) }) }
                }
            }
            Painel.TIMER -> caixaDePainel(getString(R.string.celular_cx_fechar_em)) {
                addView(FlowLayout(context, dp(8)).apply {
                    listOf(15, 30, 45, 60, 90, 120).forEach { m ->
                        addView(quadrado(if (m < 60) getString(R.string.celular_connect_timer_min, m) else getString(R.string.celular_cx_horas, m / 60, if (m % 60 > 0) getString(R.string.celular_cx_e_meia) else ""), false) {
                            ConnectCliente.timer(m); painel = null; montar()
                        })
                    }
                })
                if (timer > 0) addView(texto(14f, 0xFFF87171.toInt(), negrito = true).apply {
                    text = getString(R.string.celular_cx_cancelar_timer, timer); setPadding(0, dp(12), 0, dp(4))
                    Ui.tocavel(this); setOnClickListener { ConnectCliente.timer(0); painel = null }
                })
            }
            Painel.BRILHO -> caixaDePainel(getString(R.string.celular_cx_brilho_titulo)) {
                addView(SeekBar(context).apply {
                    max = 20; progress = brilho / 5
                    progressTintList = Ui.tingir(Ui.ACENTO); thumbTintList = Ui.tingir(Color.WHITE); progressBackgroundTintList = Ui.tingir(0x33FFFFFF)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: SeekBar, v: Int, usuario: Boolean) {}
                        override fun onStartTrackingTouch(s: SeekBar) { arrastando = true }
                        override fun onStopTrackingTouch(s: SeekBar) { arrastando = false; ConnectCliente.brilho(s.progress * 5) }
                    })
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
                addView(FlowLayout(context, dp(8)).apply {
                    listOf(0, 25, 50, 75, 100).forEach { v -> addView(quadrado(if (v == 100) getString(R.string.celular_cx_normal) else "$v%", v == brilho) { ConnectCliente.brilho(v) }) }
                })
                addView(texto(12f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_cx_brilho_dica); setPadding(0, dp(10), 0, 0) })
            }
            Painel.TELAS -> caixaDePainel(getString(R.string.celular_connect_abrir_na_tv)) {
                val telas = listOf(
                    Triple("inicio", R.string.celular_connect_t_inicio, R.drawable.ic_home), Triple("aovivo", R.string.celular_aba_tv, R.drawable.ic_live_tv),
                    Triple("ondemand", R.string.celular_connect_t_ondemand, R.drawable.ic_movie), Triple("eventos", R.string.celular_eventos, R.drawable.ic_event),
                    Triple("radios", R.string.celular_radios, R.drawable.ic_radio), Triple("busca", R.string.celular_buscar, R.drawable.ic_search),
                    Triple("perfis", R.string.celular_connect_t_perfis, R.drawable.ic_edit_perfil), Triple("ajustes", R.string.celular_ajustes, R.drawable.ic_settings))
                val grade = GridLayout(context).apply { columnCount = 4 }
                telas.forEach { (t, nome, ic) ->
                    grade.addView(texto(12f, negrito = true).apply {
                        text = getString(nome); gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                        setCompoundDrawablesRelativeWithIntrinsicBounds(0, ic, 0, 0); compoundDrawableTintList = Ui.tingir(Ui.ACENTO_CLARO); compoundDrawablePadding = dp(4)
                        background = Ui.fundo(Ui.CARTAO_CLARO, 12f, context); setPadding(dp(4), dp(12), dp(4), dp(10))
                        Ui.tocavel(this); setOnClickListener { vibrar(it); ConnectCliente.abrir(t); painel = null; montar() }
                    }, GridLayout.LayoutParams().apply { width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(dp(3), dp(3), dp(3), dp(3)) })
                }
                addView(grade)
            }
            null -> {}
        }
    }

    private fun alternar(p: Painel) { painel = if (painel == p) null else p; montar() }

    private fun barraDeNavegacao(e: JSONObject?) {
        val busca = e?.optString("screen") == "search"
        corpo.addView(linha().apply {
            background = Ui.fundo(Ui.CARTAO_FORTE, 18f, context)
            setPadding(dp(4), dp(6), dp(4), dp(6))
            addView(nav(R.drawable.ic_arrow_back, getString(R.string.celular_connect_voltar)) { ConnectCliente.tecla("BACK") })
            addView(nav(R.drawable.ic_home, getString(R.string.celular_connect_inicio)) { ConnectCliente.tecla("HOME") })
            addView(nav(R.drawable.ic_menu, getString(R.string.celular_connect_menu)) { ConnectCliente.tecla("MENU") })
            if (busca) addView(nav(R.drawable.ic_search, getString(R.string.celular_buscar), marcado = true) {})
            else addView(nav(R.drawable.ic_edit_note, getString(R.string.celular_connect_escrever), marcado = escrevendo) { escrevendo = !escrevendo; montar() })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    /** A TV está na busca: o que se digita aqui aparece lá, letra a letra. */
    private fun caixaDeBusca(e: JSONObject) {
        val c = campo(getString(R.string.celular_connect_busca_dica), InputType.TYPE_CLASS_TEXT).apply {
            setText(e.optString("searchText")); setSelection(text.length)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawableTintList = Ui.tingir(Ui.ACENTO_CLARO); compoundDrawablePadding = dp(10)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { ConnectCliente.texto(s?.toString().orEmpty()) }
            })
        }
        buscaAoVivo = c
        corpo.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    private fun caixaDeTexto() {
        val c = campo(dicaTexto ?: getString(R.string.celular_connect_escrever_dica), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        val enviar = {
            c.text.toString().trim().takeIf { it.isNotEmpty() }?.let { ConnectCliente.texto(it); c.setText(""); escrevendo = false; dicaTexto = null; montar() }
        }
        c.setOnEditorActionListener { _, acao, _ -> if (acao == EditorInfo.IME_ACTION_SEND) { enviar(); true } else false }
        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            setPadding(0, dp(12), 0, 0)
            addView(c, LinearLayout.LayoutParams(0, -2, 1f))
            addView(redondo(R.drawable.ic_check, getString(R.string.celular_enviar), 48, primario = true) { enviar() },
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        })
        c.requestFocus()
    }

    /** O disco das setas, com o OK no meio. */
    private fun discoDeSetas() {
        val lado = dp(240)
        val disco = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(0xE61A2433.toInt(), 0xE6101722.toInt())
                gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = lado / 1.6f
                setStroke(dp(1), Ui.BORDA)
            }
        }
        fun seta(icone: Int, codigo: String, gravidade: Int) = disco.addView(ImageView(this).apply {
            setImageResource(icone); imageTintList = Ui.tingir(Ui.TEXTO)
            val p = dp(20); setPadding(p, p, p, p)
            contentDescription = codigo
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT) }
            Ui.tocavel(this); setOnClickListener { vibrar(it); ConnectCliente.tecla(codigo) }
        }, FrameLayout.LayoutParams(dp(74), dp(74), gravidade))
        seta(R.drawable.ic_chevron_up, "UP", Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        seta(R.drawable.ic_chevron_down, "DOWN", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        seta(R.drawable.ic_chevron_left, "LEFT", Gravity.START or Gravity.CENTER_VERTICAL)
        seta(R.drawable.ic_chevron_right, "RIGHT", Gravity.END or Gravity.CENTER_VERTICAL)
        disco.addView(texto(22f, Ui.FUNDO, negrito = true).apply {
            text = "OK"; gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF8FF5E8.toInt(), Ui.ACENTO, Ui.ACENTO_ESCURO)).apply { shape = GradientDrawable.OVAL }
            elevation = dp(8).toFloat()
            Ui.tocavel(this); setOnClickListener { vibrar(it); digitado = ""; ConnectCliente.tecla("OK") }
        }, FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER))
        corpo.addView(disco, LinearLayout.LayoutParams(lado, lado).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(18); bottomMargin = dp(6) })
    }

    /** Volume à esquerda, 123 e multi (ou play) no meio, canal à direita. */
    private fun grupoDeBaixo(e: JSONObject?, aoVivo: Boolean) {
        val mudo = e?.optBoolean("muted") == true
        val multi = e?.optBoolean("multi") == true
        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            setPadding(0, dp(14), 0, 0)
            addView(balanca(R.drawable.ic_add, if (mudo) R.drawable.ic_volume_off else R.drawable.ic_volume_up, "VOL", R.drawable.ic_remove, meioMarcado = mudo,
                cima = { ConnectCliente.volume(5) }, meio = { ConnectCliente.mudo(!mudo) }, baixo = { ConnectCliente.volume(-5) }))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(ferramenta(R.drawable.ic_dialpad, "123") { pagina = Pagina.NUMEROS; montar() })
                addView(ferramenta(
                    if (aoVivo) R.drawable.ic_multi_tela else if (e?.optBoolean("playing") == true) R.drawable.ic_pause else R.drawable.ic_play,
                    getString(if (aoVivo) (if (multi) R.string.celular_connect_tela_unica else R.string.celular_connect_multi_curto) else R.string.celular_connect_play), marcada = aoVivo && multi) {
                    if (aoVivo) ConnectCliente.multiTela(!multi) else ConnectCliente.pausar()
                }, LinearLayout.LayoutParams(-1, dp(62)).apply { topMargin = dp(12) })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14); marginEnd = dp(14) })
            addView(balanca(R.drawable.ic_chevron_up, R.drawable.ic_live_tv, "CH", R.drawable.ic_chevron_down,
                cima = { ConnectCliente.tecla("CH_UP") }, meio = null, baixo = { ConnectCliente.tecla("CH_DOWN") }))
        })
    }

    // ---------- filme ou série na TV ----------

    private fun controleDoFilme(e: JSONObject, vod: JSONObject) {
        filmeTocando = e.optBoolean("playing")
        filmePos = vod.optLong("pos"); filmeDur = vod.optLong("dur"); filmeEm = SystemClock.elapsedRealtime()
        val temporadas = vod.optJSONArray("temporadas")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
        val serie = vod.optBoolean("serie") && temporadas.isNotEmpty()
        val ouvindo = SomDaTv.telaAtual != null

        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            addView(FrameLayout(context).apply {
                background = Ui.fundo(Ui.CARTAO_FORTE, 12f, context); clipToOutline = true
                val capa = vod.optString("poster")
                if (capa.isNotBlank()) addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; load(capa) { crossfade(true) } }, FrameLayout.LayoutParams(-1, -1))
                else addView(img(R.drawable.ic_movie, Ui.ACENTO), FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(92), dp(136)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
                addView(texto(11f, Ui.ACENTO_CLARO, negrito = true).apply {
                    text = getString(if (serie) R.string.celular_cx_serie else R.string.celular_cx_filme) + "  ·  " + getString(if (filmeTocando) R.string.celular_cx_tocando else R.string.celular_cx_pausado)
                    letterSpacing = 0.1f
                })
                addView(texto(20f, negrito = true).apply { text = vod.optString("title"); maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4), 0, 0) })
                vod.optString("subtitle").takeIf { it.isNotBlank() }?.let { addView(texto(14f, Ui.SECUNDARIO).apply { text = it; maxLines = 2; setPadding(0, dp(2), 0, 0) }) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        // A barra: anda sozinha entre um aviso da TV e outro; arrastar leva a TV ao ponto.
        val dur = filmeDur
        val pos = posicaoDoFilme()
        barraFilme = SeekBar(this).apply {
            max = 1000; progress = if (dur > 0) (pos * 1000 / dur).toInt() else 0; isEnabled = dur > 0
            progressTintList = Ui.tingir(Ui.ACENTO); thumbTintList = Ui.tingir(Ui.ACENTO); progressBackgroundTintList = Ui.tingir(0x38FFFFFF)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, usuario: Boolean) { if (usuario) { tempoFilme?.text = tempo(dur * v / 1000); restoFilme?.text = "-" + tempo(dur - dur * v / 1000) } }
                override fun onStartTrackingTouch(s: SeekBar) { arrastando = true }
                override fun onStopTrackingTouch(s: SeekBar) {
                    arrastando = false; val alvo = dur * s.progress / 1000
                    filmePos = alvo; filmeEm = SystemClock.elapsedRealtime(); ConnectCliente.irPara(alvo)
                }
            })
        }
        corpo.addView(barraFilme, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        corpo.addView(linha().apply {
            setPadding(dp(14), 0, dp(14), 0)
            tempoFilme = texto(12f, Ui.SECUNDARIO).apply { text = tempo(pos) }
            restoFilme = texto(12f, Ui.SECUNDARIO).apply { text = if (dur > 0) "-" + tempo(dur - pos) else "--:--" }
            addView(tempoFilme, LinearLayout.LayoutParams(0, -2, 1f)); addView(restoFilme)
        })

        fun pular(delta: Long) {
            val alvo = (posicaoDoFilme() + delta).coerceIn(0, if (dur > 0) dur - 1000 else Long.MAX_VALUE)
            filmePos = alvo; filmeEm = SystemClock.elapsedRealtime(); atualizarFilme(); ConnectCliente.pular(delta)
        }
        corpo.addView(linha(Gravity.CENTER).apply {
            setPadding(0, dp(10), 0, 0)
            addView(transporte(R.drawable.ic_replay, "-30") { pular(-30_000) })
            addView(transporte(R.drawable.ic_replay_10, null) { pular(-10_000) })
            addView(redondo(if (filmeTocando) R.drawable.ic_pause else R.drawable.ic_play, getString(R.string.celular_connect_pausar), 68, primario = true, cor = Ui.ACENTO) { ConnectCliente.pausar() },
                LinearLayout.LayoutParams(dp(68), dp(68)).apply { marginStart = dp(10); marginEnd = dp(10) })
            addView(transporte(R.drawable.ic_forward_10, null) { pular(10_000) })
            addView(transporte(R.drawable.ic_replay, "+30", espelhar = true) { pular(30_000) })
        })

        val noAr = vod.optInt("temporada") to vod.optInt("episodio")
        corpo.addView(FlowLayout(this, dp(8)).apply {
            if (serie) addView(acao(R.drawable.ic_episodes, getString(R.string.celular_cx_episodios), episodiosAbertos) { episodiosAbertos = !episodiosAbertos; montar() })
            if (serie && noAr.first > 0 && noAr.second > 0) addView(acao(R.drawable.ic_skip_next, getString(R.string.celular_cx_proximo)) { ConnectCliente.escolherEpisodio(noAr.first, noAr.second + 1) })
            val fontes = e.optJSONArray("fontes")
            if (fontes != null && fontes.length() > 1) addView(acao(R.drawable.ic_layers, getString(R.string.celular_cx_fonte_de, e.optInt("fonteAtual", 0) + 1, fontes.length()), painel == Painel.FONTES) { alternar(Painel.FONTES) })
            else if (e.optInt("versaoConnect") < 2) addView(acao(R.drawable.ic_refresh, getString(R.string.celular_cx_outra_fonte)) { ConnectCliente.fonte(1) })
            val faixas = e.optJSONObject("faixas")
            if (faixas != null && ((faixas.optJSONArray("audio")?.length() ?: 0) > 1 || (faixas.optJSONArray("legendas")?.length() ?: 0) > 0))
                addView(acao(R.drawable.ic_subtitles, getString(R.string.celular_cx_audio_legenda), painel == Painel.FAIXAS) { alternar(Painel.FAIXAS) })
            addView(acao(R.drawable.ic_headset, getString(if (ouvindo) R.string.celular_cx_no_celular else R.string.celular_cx_ouvir_aqui), ouvindo) { pagina = Pagina.AUDIO; montar() })
            addView(acao(R.drawable.ic_remove, getString(R.string.celular_connect_vol_menos)) { ConnectCliente.volume(-5) })
            addView(acao(R.drawable.ic_add, getString(R.string.celular_connect_vol_mais)) { ConnectCliente.volume(5) })
            addView(acao(R.drawable.ic_grid, getString(R.string.celular_connect_setas), setasNoFilme) { setasNoFilme = !setasNoFilme; montar() })
            addView(acao(R.drawable.ic_close, getString(R.string.celular_cx_sair)) { ConnectCliente.tecla("BACK") })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        // Fontes e faixas abrem aqui também.
        if (painel == Painel.FONTES || painel == Painel.FAIXAS) {
            val fontes = e.optJSONArray("fontes"); val faixas = e.optJSONObject("faixas")
            if (painel == Painel.FONTES && fontes != null) caixaDePainel(getString(R.string.celular_connect_escolha_fonte)) {
                for (i in 0 until fontes.length()) fontes.optJSONObject(i)?.let { f ->
                    addView(itemDeLista(f.optString("rotulo").ifBlank { getString(R.string.celular_cx_fonte_n, i + 1) }, f.optString("detalhe"), i == e.optInt("fonteAtual", 0)) { ConnectCliente.escolherFonte(i); painel = null })
                }
            }
            if (painel == Painel.FAIXAS && faixas != null) caixaDePainel(null) {
                val audio = faixas.optJSONArray("audio")
                if (audio != null && audio.length() > 1) {
                    addView(tituloDePainel(getString(R.string.celular_cx_audio)))
                    for (i in 0 until audio.length()) audio.optJSONObject(i)?.let { a -> addView(itemDeLista(a.optString("rotulo"), null, a.optBoolean("ativa")) { ConnectCliente.escolherFaixa("audio", i) }) }
                }
                val leg = faixas.optJSONArray("legendas")
                if (leg != null && leg.length() > 0) {
                    addView(tituloDePainel(getString(R.string.celular_cx_legenda)))
                    addView(itemDeLista(getString(R.string.celular_connect_sem_legenda), null, faixas.optBoolean("semLegenda")) { ConnectCliente.escolherFaixa("legenda", -1) })
                    for (i in 0 until leg.length()) leg.optJSONObject(i)?.let { l -> addView(itemDeLista(l.optString("rotulo"), null, l.optBoolean("ativa")) { ConnectCliente.escolherFaixa("legenda", i) }) }
                }
            }
        }
        if (serie && episodiosAbertos) episodiosDaSerie(vod, temporadas, noAr)
    }

    private fun episodiosDaSerie(vod: JSONObject, temporadas: List<Int>, noAr: Pair<Int, Int>) {
        if (temporadaAberta == 0) temporadaAberta = noAr.first.takeIf { it > 0 } ?: temporadas.firstOrNull() ?: 0
        if (temporadaAberta == 0) return
        corpo.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(linha().apply {
                temporadas.forEach { t ->
                    addView(chip(getString(R.string.celular_temporada_n, t), marcado = t == temporadaAberta) {
                        temporadaAberta = t; episodios = null; ConnectCliente.pedirEpisodios(t); montar()
                    })
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val lista = episodios
        if (lista == null) {
            ConnectCliente.pedirEpisodios(temporadaAberta)
            corpo.addView(linha(Gravity.CENTER).apply {
                setPadding(0, dp(16), 0, dp(8))
                addView(ProgressBar(context).apply { indeterminateTintList = Ui.tingir(Ui.ACENTO_CLARO) }, LinearLayout.LayoutParams(dp(24), dp(24)))
            })
            return
        }
        if (lista.length() == 0) { corpo.addView(texto(13f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_connect_sem_eps); setPadding(dp(4), dp(10), 0, 0) }); return }
        corpo.addView(cartao().apply {
            setPadding(dp(6), dp(6), dp(6), dp(6))
            for (i in 0 until lista.length()) {
                val ep = lista.optJSONObject(i) ?: continue
                val n = ep.optInt("numero")
                val agora = temporadaAberta == noAr.first && n == noAr.second
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    if (agora) background = Ui.fundo(Ui.ACENTO_SUAVE, 10f, context)
                    Ui.tocavel(this); setOnClickListener { vibrar(it); ConnectCliente.escolherEpisodio(temporadaAberta, n) }
                    addView(texto(14f, if (agora) Ui.ACENTO_CLARO else Ui.SECUNDARIO, negrito = true).apply { text = n.toString(); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(32), -2))
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, dp(8), 0)
                        addView(texto(14f, negrito = agora).apply { text = ep.optString("titulo").ifBlank { getString(R.string.celular_episodio_n, n) }; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        val visto = ep.optDouble("visto", 0.0)
                        if (visto > 0) addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 1000; progress = (visto * 1000).toInt()
                            progressTintList = Ui.tingir(Ui.ACENTO); progressBackgroundTintList = Ui.tingir(Ui.CARTAO_CLARO)
                        }, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(5) })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    if (agora) addView(selo(getString(R.string.celular_connect_no_ar), Ui.ACENTO))
                    else addView(img(R.drawable.ic_play, Ui.SECUNDARIO), LinearLayout.LayoutParams(dp(20), dp(20)))
                })
            }
        })
    }

    private fun cartaoSincronia() {
        val tv = ConnectCliente.tv ?: return
        val e = ConnectCliente.escolha(tv.id)
        corpo.addView(cartao(aoTocar = { perguntarSincronia(tv, forcar = true) }).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.ACENTO) }
                addView(img(R.drawable.ic_sync, Ui.FUNDO), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
                addView(texto(15f, negrito = true).apply { text = getString(R.string.celular_connect_sinc_titulo_curto) })
                addView(texto(12f, Ui.SECUNDARIO).apply {
                    text = if (e?.alguma == true) listOfNotNull(
                        getString(R.string.celular_connect_s_favoritos).takeIf { e.favoritos }, getString(R.string.celular_connect_s_listas).takeIf { e.listas },
                        getString(R.string.celular_connect_s_addons).takeIf { e.addons }, getString(R.string.celular_connect_s_historico).takeIf { e.historico },
                    ).joinToString(" · ") else getString(R.string.celular_connect_sinc_desligada)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(img(R.drawable.ic_chevron_right, Ui.SECUNDARIO), LinearLayout.LayoutParams(dp(22), dp(22)))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })
        corpo.addView(botaoLargo(getString(R.string.celular_connect_enviar_addons), R.drawable.ic_grid) {
            lifecycleScope.launch(semDerrubar) {
                val ok = ConnectCliente.enviarAddons()
                Toast.makeText(this@RemotoActivity, if (ok) R.string.celular_connect_addons_ok else R.string.celular_connect_addons_falhou, Toast.LENGTH_SHORT).show()
            }
        })
        corpo.addView(texto(15f, 0xFFF87171.toInt(), negrito = true).apply {
            text = getString(R.string.celular_connect_desconectar); gravity = Gravity.CENTER
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_power, 0, 0, 0); compoundDrawableTintList = Ui.tingir(0xFFF87171.toInt()); compoundDrawablePadding = dp(8)
            setPadding(dp(16), dp(16), dp(16), dp(8))
            Ui.tocavel(this); setOnClickListener { confirmarDesconectar() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(6) })
    }

    // ---------- números ----------

    private fun paginaNumeros() {
        corpo.addView(texto(22f, negrito = true).apply { text = getString(R.string.celular_connect_numeros_titulo); setPadding(0, 0, 0, dp(4)) })
        val visor = texto(42f, negrito = true).apply { text = digitado.ifEmpty { "– – –" }; letterSpacing = 0.1f }
        corpo.addView(cartao(fundo = Ui.CARTAO_FORTE, borda = 0x664FE3D0).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(texto(11f, Ui.ACENTO_CLARO, negrito = true).apply { text = getString(R.string.celular_connect_canal_selecionado); letterSpacing = 0.12f })
                addView(visor)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (digitado.isNotEmpty()) addView(redondo(R.drawable.ic_backspace, getString(R.string.celular_connect_apagar_digito), 48) {
                digitado = digitado.dropLast(1); ConnectCliente.tecla("DEL"); montar()
            })
        })
        val grade = GridLayout(this).apply { columnCount = 3 }
        fun tecla(v: View) = grade.addView(v, GridLayout.LayoutParams().apply {
            width = 0; height = dp(70); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(dp(6), dp(6), dp(6), dp(6))
        })
        (1..9).forEach { n -> tecla(numero(n.toString())) }
        tecla(texto(14f, 0xFFF87171.toInt(), negrito = true).apply {
            text = getString(R.string.celular_connect_limpar); gravity = Gravity.CENTER
            background = Ui.fundo(0x22F87171, 18f, context)
            Ui.tocavel(this); setOnClickListener { vibrar(it); digitado = ""; ConnectCliente.tecla("CLEAR"); montar() }
        })
        tecla(numero("0"))
        tecla(texto(18f, Ui.FUNDO, negrito = true).apply {
            text = "OK"; gravity = Gravity.CENTER; background = Ui.fundo(Ui.ACENTO, 18f, context)
            Ui.tocavel(this); setOnClickListener { vibrar(it); digitado = ""; ConnectCliente.tecla("OK"); montar() }
        })
        corpo.addView(grade, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        corpo.addView(texto(13f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_connect_numeros_dica); gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) })
    }

    private fun numero(n: String) = texto(26f, negrito = true).apply {
        text = n; gravity = Gravity.CENTER; background = Ui.fundo(Ui.CARTAO_FORTE, 18f, context, Ui.BORDA)
        Ui.tocavel(this); setOnClickListener { vibrar(it); digitado = (digitado + n).takeLast(4); ConnectCliente.tecla(n); montar() }
    }

    // ---------- som da TV no fone ----------

    private fun paginaAudio() {
        val e = ConnectCliente.estado
        val multi = e?.optBoolean("multi") == true
        val telas = ConnectCliente.telas()
        val ativa = e?.optInt("active") ?: 0
        val tvAudio = e?.optString("tvAudio")?.ifBlank { null } ?: if (ativa == 1) "1" else "0"
        val aqui = SomDaTv.telaAtual
        val emFilme = e?.optString("mode") == "vod"

        corpo.addView(texto(24f, negrito = true).apply { text = getString(R.string.celular_cx_audio_titulo) })
        corpo.addView(texto(14f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_cx_audio_sub); setPadding(0, dp(4), 0, 0) })

        // O que está no ar (as duas telas na multi tela; tocar numa dá o foco a ela).
        if (emFilme) e?.optJSONObject("vod")?.let { v ->
            corpo.addView(cartao().apply {
                addView(linha(Gravity.CENTER_VERTICAL).apply {
                    addView(selo(getString(R.string.celular_cx_tv_filme), Ui.INFO), LinearLayout.LayoutParams(-2, -2))
                    addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                    if (aqui != null) addView(selo(getString(R.string.celular_cx_audio_ativo), Ui.ROXO, R.drawable.ic_headset))
                })
                addView(linha(Gravity.CENTER_VERTICAL).apply {
                    setPadding(0, dp(10), 0, 0)
                    addView(logo(v.optString("poster"), R.drawable.ic_movie, 40, 58, cortar = true))
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                        addView(texto(17f, negrito = true).apply { text = v.optString("title"); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        v.optString("subtitle").takeIf { it.isNotBlank() }?.let { addView(texto(13f, Ui.SECUNDARIO).apply { text = it; maxLines = 1 }) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                })
            })
        } else if (multi) {
            corpo.addView(linha().apply {
                telas.forEach { t ->
                    val idx = t.optInt("idx")
                    val foco = idx == ativa
                    addView(cartao(borda = if (foco) Ui.ACENTO else Ui.BORDA, aoTocar = { ConnectCliente.telaAtiva(idx) }).apply {
                        addView(linha(Gravity.CENTER_VERTICAL).apply {
                            addView(selo(getString(R.string.celular_cx_canal_n, idx + 1), if (foco) Ui.ACENTO else Ui.CARTAO_CLARO))
                            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                            if (aqui == idx.toString() || aqui == "both") addView(img(R.drawable.ic_headset, Ui.ROXO), LinearLayout.LayoutParams(dp(18), dp(18)))
                        })
                        addView(logo(t.optString("logo"), R.drawable.ic_live_tv, 64, 40), LinearLayout.LayoutParams(dp(64), dp(40)).apply { topMargin = dp(10) })
                        addView(texto(14f, negrito = true).apply { text = t.optString("channel"); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, 0) })
                        addView(texto(12f, Ui.SECUNDARIO).apply { text = t.optString("program"); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        addView(texto(11f, if (foco) Ui.ACENTO_CLARO else Ui.FRACO, negrito = true).apply {
                            text = getString(if (foco) R.string.celular_cx_foco else R.string.celular_cx_toque_foco); setPadding(0, dp(6), 0, 0)
                        })
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx > 0) marginStart = dp(10) })
                }
            })
        } else telas.firstOrNull()?.let { t ->
            corpo.addView(cartao().apply {
                addView(linha(Gravity.CENTER_VERTICAL).apply {
                    addView(selo(getString(R.string.celular_cx_tv_ao_vivo), Ui.INFO))
                    addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                    if (aqui != null) addView(selo(getString(R.string.celular_cx_audio_ativo), Ui.ROXO, R.drawable.ic_headset))
                })
                addView(linha(Gravity.CENTER_VERTICAL).apply {
                    setPadding(0, dp(10), 0, 0)
                    addView(logo(t.optString("logo"), R.drawable.ic_live_tv, 60, 44))
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                        addView(texto(17f, negrito = true).apply { text = t.optString("channel"); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        addView(texto(13f, Ui.SECUNDARIO).apply { text = t.optString("program"); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                })
            })
        }

        // O que está acontecendo, em uma frase.
        val (icCena, cena) = cenario(multi, tvAudio, aqui)
        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            background = Ui.fundo(0x264FE3D0, 16f, context, 0x664FE3D0)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(img(icCena, Ui.ACENTO_CLARO), LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(texto(14f, 0xFFD5FBF6.toInt()).apply { text = cena; setPadding(dp(14), 0, 0, 0); setLineSpacing(0f, 1.15f) }, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        // Alto-falantes da TV.
        secao(R.drawable.ic_volume_up, Ui.ACENTO_CLARO, getString(R.string.celular_cx_alto_falantes), getString(R.string.celular_cx_alto_falantes_d))
        corpo.addView(linha().apply {
            if (multi) {
                addView(opcaoGrande(R.drawable.ic_volume_up, getString(R.string.celular_cx_som_canal, 1), tvAudio == "0", Ui.ACENTO) { ConnectCliente.somDaTv("0") })
                addView(opcaoGrande(R.drawable.ic_volume_up, getString(R.string.celular_cx_som_canal, 2), tvAudio == "1", Ui.ACENTO) { ConnectCliente.somDaTv("1") })
            } else addView(opcaoGrande(R.drawable.ic_volume_up, getString(R.string.celular_cx_som_ligado), tvAudio != "mute", Ui.ACENTO) { ConnectCliente.somDaTv(if (ativa == 1) "1" else "0") })
            addView(opcaoGrande(R.drawable.ic_volume_off, getString(R.string.celular_cx_mudo_tv), tvAudio == "mute", Ui.ACENTO) { ConnectCliente.somDaTv("mute") })
        })

        // Som neste celular.
        secao(R.drawable.ic_headset, Ui.ROXO, getString(R.string.celular_cx_som_celular), getString(R.string.celular_cx_som_celular_d))
        corpo.addView(linha().apply {
            addView(opcaoGrande(R.drawable.ic_volume_off, getString(R.string.celular_cx_desligado), aqui == null, Ui.ROXO) { SomDaTv.parar(this@RemotoActivity); montar() })
            if (multi) {
                addView(opcaoGrande(R.drawable.ic_headset, getString(R.string.celular_cx_ouvir_canal, 1), aqui == "0", Ui.ROXO) { ligarSom("0") })
                addView(opcaoGrande(R.drawable.ic_headset, getString(R.string.celular_cx_ouvir_canal, 2), aqui == "1", Ui.ROXO) { ligarSom("1") })
                addView(opcaoGrande(R.drawable.ic_headset, getString(R.string.celular_cx_ambos), aqui == "both", Ui.ROXO) { ligarSom("both") })
            } else addView(opcaoGrande(R.drawable.ic_headset, getString(R.string.celular_cx_ouvir_celular), aqui != null, Ui.ROXO) { ligarSom("0") })
        })

        // Sincronia (só com o som ligado aqui).
        if (aqui != null) {
            val atraso = SomDaTv.atrasoFone(this)
            corpo.addView(cartao().apply {
                addView(linha(Gravity.CENTER_VERTICAL).apply {
                    addView(img(R.drawable.ic_sync, Ui.ACENTO_CLARO), LinearLayout.LayoutParams(dp(22), dp(22)))
                    addView(texto(16f, negrito = true).apply { text = getString(R.string.celular_cx_sinc_titulo); setPadding(dp(10), 0, dp(8), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(texto(13f, Ui.ACENTO_CLARO, negrito = true).apply {
                        text = if (atraso == 0) getString(R.string.celular_cx_automatico) else (if (atraso > 0) "+" else "") + "%.1fs".format(atraso / 1000.0)
                        background = Ui.fundo(Ui.ACENTO_SUAVE, 8f, context, Ui.ACENTO_CLARO); setPadding(dp(10), dp(4), dp(10), dp(4))
                    })
                })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Ui.fundo(0x66000000, 12f, context); setPadding(dp(14), dp(10), dp(14), dp(10))
                    fun linhaDeStatus(rotulo: String, valor: TextView) = addView(linha(Gravity.CENTER_VERTICAL).apply {
                        setPadding(0, dp(3), 0, dp(3))
                        addView(texto(14f, Ui.SECUNDARIO).apply { text = rotulo }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(valor)
                    })
                    linhaDeStatus(getString(R.string.celular_cx_buffer_tv), texto(14f, negrito = true).also { rotuloBuffer = it })
                    linhaDeStatus(getString(R.string.celular_cx_tocando_em), texto(14f, Ui.ACENTO_CLARO, negrito = true).also { rotuloTocandoEm = it })
                    linhaDeStatus(getString(R.string.celular_cx_situacao), texto(13f, 0xFF34D399.toInt(), negrito = true).also { rotuloDiferenca = it })
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                atualizarSincronia()
                addView(texto(13f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_cx_sinc_desc); setPadding(0, dp(12), 0, 0); setLineSpacing(0f, 1.15f) })
                addView(botaoLargo(getString(R.string.celular_cx_sinc_buffer), R.drawable.ic_refresh, primario = true) {
                    SomDaTv.definirAtrasoFone(context, 0); SomDaTv.ressincronizar()
                    ConnectCliente.pedirSincronia(); Toast.makeText(context, R.string.celular_som_sincronizando, Toast.LENGTH_SHORT).show(); montar()
                })
                addView(texto(13f, Ui.SECUNDARIO, negrito = true).apply { text = getString(R.string.celular_cx_ajuste_fino); setPadding(0, dp(14), 0, dp(6)) })
                addView(linha().apply {
                    listOf(-1000 to "-1s", -200 to "-0.2s").forEach { (d, r) -> addView(passo(r, false) { mudarAtraso(atraso + d) }) }
                    addView(passo(getString(R.string.celular_cx_zerar), false, fraco = true) { mudarAtraso(0) })
                    listOf(200 to "+0.2s", 1000 to "+1s").forEach { (d, r) -> addView(passo(r, false) { mudarAtraso(atraso + d) }) }
                })
                addView(texto(13f, Ui.SECUNDARIO, negrito = true).apply { text = getString(R.string.celular_cx_saltos); setPadding(0, dp(14), 0, dp(6)) })
                addView(linha().apply {
                    listOf(2000, 5000, 8000, 10000, 12000, 15000).forEach { p -> addView(passo("+${p / 1000}s", atraso == p, pequeno = true) { mudarAtraso(p) }) }
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        }

        corpo.addView(View(this).apply { setBackgroundColor(Ui.BORDA) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(20) })
        corpo.addView(botaoLargo(getString(if (multi) R.string.celular_cx_sair_multi else R.string.celular_cx_dividir), R.drawable.ic_multi_tela) { ConnectCliente.multiTela(!multi) })
    }

    private fun mudarAtraso(ms: Int) { SomDaTv.definirAtrasoFone(this, ms); montar() }

    private fun cenario(multi: Boolean, tvAudio: String, aqui: String?): Pair<Int, String> = when {
        multi && tvAudio == "0" && aqui == "1" -> R.drawable.ic_auto_awesome to getString(R.string.celular_cx_cena_duas, 1, 2)
        multi && tvAudio == "1" && aqui == "0" -> R.drawable.ic_auto_awesome to getString(R.string.celular_cx_cena_duas, 2, 1)
        multi && tvAudio == "mute" && (aqui == "0" || aqui == "1") -> R.drawable.ic_volume_off to getString(R.string.celular_cx_cena_silencio_canal, if (aqui == "0") 1 else 2)
        multi && aqui == "both" -> R.drawable.ic_headset to getString(R.string.celular_cx_cena_ambos)
        multi && aqui == null -> R.drawable.ic_phone_android to getString(R.string.celular_cx_cena_so_tv)
        multi -> R.drawable.ic_campaign to getString(R.string.celular_cx_cena_mesmo_canal, if (tvAudio == "1") 2 else 1)
        aqui != null && tvAudio == "mute" -> R.drawable.ic_volume_off to getString(R.string.celular_cx_cena_silencio)
        aqui != null -> R.drawable.ic_campaign to getString(R.string.celular_cx_cena_juntos)
        else -> R.drawable.ic_phone_android to getString(R.string.celular_cx_cena_desligado)
    }

    private fun ligarSom(tela: String) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        SomDaTv.ligar(this, tela)
        montar()
    }

    // ---------- diálogos ----------

    /** A pergunta da sincronia aberta: uma de cada vez (a TV pode mandar o welcome de novo). */
    private var dialogoSinc: AlertDialog? = null

    private fun perguntarSincronia(tv: ConnectCliente.Tv, forcar: Boolean = false) {
        if (dialogoSinc?.isShowing == true) { ConnectCliente.dispensarPergunta(); return }
        if (!forcar && ConnectCliente.escolha(tv.id) != null) return
        val atual = ConnectCliente.escolha(tv.id) ?: ConnectCliente.Escolha.TUDO
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(22), dp(22), dp(18))
            background = Ui.fundo(0xF2121824.toInt(), 24f, context, Ui.BORDA)
        }
        caixa.addView(linha(Gravity.CENTER_VERTICAL).apply {
            addView(FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.ACENTO) }
                addView(img(R.drawable.ic_sync, Ui.FUNDO), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
                addView(texto(18f, negrito = true).apply { text = getString(R.string.celular_connect_sinc_pergunta, tv.nome) })
                addView(texto(13f, Ui.SECUNDARIO).apply { text = getString(R.string.celular_connect_sinc_explica); setPadding(0, dp(4), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        fun chave(ic: Int, titulo: Int, detalhe: Int, ligado: Boolean): Switch {
            val s = Switch(this).apply {
                isChecked = ligado
                thumbTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.WHITE, 0xFFB0B0C0.toInt()))
                trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.ACENTO, 0xFF3A3F4A.toInt()))
            }
            caixa.addView(View(this).apply { setBackgroundColor(Ui.BORDA) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(14) })
            caixa.addView(linha(Gravity.CENTER_VERTICAL).apply {
                setPadding(0, dp(12), 0, 0)
                addView(img(ic, Ui.SECUNDARIO), LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0)
                    addView(texto(16f, negrito = true).apply { text = getString(titulo) })
                    addView(texto(13f, Ui.SECUNDARIO).apply { text = getString(detalhe) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(s)
                setOnClickListener { s.isChecked = !s.isChecked }
            })
            return s
        }
        val fav = chave(R.drawable.ic_star, R.string.celular_connect_s_favoritos, R.string.celular_connect_s_favoritos_d, atual.favoritos)
        val lis = chave(R.drawable.ic_list, R.string.celular_connect_s_listas, R.string.celular_connect_s_listas_d, atual.listas)
        val add = chave(R.drawable.ic_apps, R.string.celular_connect_s_addons, R.string.celular_connect_s_addons_d, atual.addons)
        val his = chave(R.drawable.ic_history, R.string.celular_connect_s_historico, R.string.celular_connect_s_historico_d, atual.historico)
        lateinit var dialogo: AlertDialog
        caixa.addView(texto(16f, Ui.sobre(Ui.ACENTO), negrito = true).apply {
            text = getString(R.string.celular_connect_sinc_sim_curto); gravity = Gravity.CENTER
            background = Ui.fundo(Ui.ACENTO, 18f, context); setPadding(0, dp(15), 0, dp(15))
            Ui.tocavel(this); setOnClickListener {
                ConnectCliente.definirEscolha(tv.id, ConnectCliente.Escolha(fav.isChecked, lis.isChecked, add.isChecked, his.isChecked)); dialogo.dismiss()
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        caixa.addView(texto(15f, Ui.SECUNDARIO, negrito = true).apply {
            text = getString(R.string.celular_connect_sinc_nao_curto); gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(4))
            Ui.tocavel(this); setOnClickListener { ConnectCliente.definirEscolha(tv.id, ConnectCliente.Escolha.NADA); dialogo.dismiss() }
        })
        dialogo = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(caixa) }).setCancelable(false).create()
        dialogo.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dialogo.show()
        dialogoSinc = dialogo
        ConnectCliente.dispensarPergunta()
    }

    private fun confirmarDesconectar() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.celular_connect_desconectar)
            .setMessage(getString(R.string.celular_connect_desconectar_texto, ConnectCliente.tv?.nome ?: "TV"))
            .setPositiveButton(R.string.celular_connect_desconectar) { _, _ -> ConnectCliente.desconectar() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Android 17: sem esta permissão, nenhum aparelho da rede responde. */
    private fun pedirPermissaoDeRede() {
        val permissao = "android.permission.ACCESS_LOCAL_NETWORK"
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(permissao) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(permissao), 8)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 8) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) ConnectCliente.procurar()
            else AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(R.string.celular_connect_permissao_titulo).setMessage(R.string.celular_connect_permissao_texto)
                .setPositiveButton(R.string.celular_connect_abrir_config) { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    // ---------- peças ----------

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun vibrar(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    private fun texto(sp: Float, cor: Int = Ui.TEXTO, negrito: Boolean = false) = Ui.texto(this, sp, cor, negrito)
    private fun tempo(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
    private fun img(res: Int, cor: Int) = ImageView(this).apply { setImageResource(res); imageTintList = Ui.tingir(cor) }

    private fun linha(gravidade: Int = Gravity.NO_GRAVITY) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = gravidade }

    private fun cartao(fundo: Int = Ui.CARTAO_FORTE, borda: Int = Ui.BORDA, aoTocar: (() -> Unit)? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.fundo(fundo, 18f, context).apply { setStroke(dp(1), borda) }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        if (aoTocar != null) { Ui.tocavel(this); setOnClickListener { aoTocar() } }
    }

    /** A logo do canal (ou a capa), num quadro escuro; sem imagem, o ícone. */
    private fun logo(url: String?, reserva: Int, largura: Int, altura: Int, cortar: Boolean = false) = FrameLayout(this).apply {
        background = Ui.fundo(0x80000000.toInt(), 10f, context); clipToOutline = true
        val icone = img(reserva, Ui.SECUNDARIO)
        addView(icone, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        if (!url.isNullOrBlank()) addView(ImageView(context).apply {
            scaleType = if (cortar) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            if (!cortar) { val p = dp(5); setPadding(p, p, p, p) }
            load(url) { crossfade(true); listener(onSuccess = { _, _ -> icone.visibility = View.GONE }) }
        }, FrameLayout.LayoutParams(-1, -1))
        layoutParams = LinearLayout.LayoutParams(dp(largura), dp(altura))
    }

    private fun selo(t: String, cor: Int, icone: Int = 0) = texto(11f, Ui.sobre(cor), negrito = true).apply {
        text = t; letterSpacing = 0.06f; gravity = Gravity.CENTER_VERTICAL
        if (icone != 0) { setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, 0, 0); compoundDrawableTintList = Ui.tingir(Ui.sobre(cor)); compoundDrawablePadding = dp(5) }
        background = Ui.fundo(cor, 6f, context); setPadding(dp(8), dp(4), dp(8), dp(4))
    }

    private fun aviso(icone: Int, titulo: String, corpoTexto: String) = linha().apply {
        background = Ui.fundo(0xFF2A2418.toInt(), 14f, context, 0xFF8A6A1E.toInt())
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(img(icone, 0xFFF59E0B.toInt()), LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
            addView(texto(15f, 0xFFF59E0B.toInt(), negrito = true).apply { text = titulo })
            addView(texto(13f, Ui.SECUNDARIO).apply { text = corpoTexto; setPadding(0, dp(4), 0, 0); setLineSpacing(0f, 1.15f) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun secao(icone: Int, cor: Int, titulo: String, sub: String) {
        corpo.addView(linha(Gravity.CENTER_VERTICAL).apply {
            setPadding(0, dp(22), 0, 0)
            addView(img(icone, cor), LinearLayout.LayoutParams(dp(26), dp(26)))
            addView(texto(19f, negrito = true).apply { text = titulo; setPadding(dp(10), 0, 0, 0) })
        })
        corpo.addView(texto(14f, Ui.SECUNDARIO).apply { text = sub; setPadding(0, dp(4), 0, dp(4)) })
    }

    private fun icone(res: Int, descricao: String, tamanho: Int, fundo: Boolean = true, aoTocar: () -> Unit) = ImageView(this).apply {
        setImageResource(res); imageTintList = Ui.tingir(Ui.TEXTO); contentDescription = descricao
        val p = dp(9); setPadding(p, p, p, p)
        if (fundo) background = Ui.fundo(Ui.CARTAO_FORTE, (tamanho / 2).toFloat(), context)
        Ui.tocavel(this); setOnClickListener { aoTocar() }
        layoutParams = LinearLayout.LayoutParams(dp(tamanho), dp(tamanho))
    }

    private fun redondo(res: Int, descricao: String, tamanho: Int, primario: Boolean = false, cor: Int = Ui.ACENTO, aoTocar: () -> Unit) = ImageView(this).apply {
        setImageResource(res); contentDescription = descricao
        imageTintList = Ui.tingir(if (primario) Ui.sobre(cor) else Ui.TEXTO)
        val p = dp(tamanho / 4); setPadding(p, p, p, p)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (primario) cor else Ui.CARTAO_CLARO) }
        if (primario) elevation = dp(6).toFloat()
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(dp(tamanho), dp(tamanho))
    }

    private fun transporte(icone: Int, rotulo: String?, espelhar: Boolean = false, aoTocar: () -> Unit) = FrameLayout(this).apply {
        addView(ImageView(context).apply { setImageResource(icone); imageTintList = Ui.tingir(Ui.TEXTO); if (espelhar) scaleX = -1f },
            FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        if (rotulo != null) addView(texto(8f, negrito = true).apply { text = rotulo.trimStart('+', '-'); gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER).apply { topMargin = dp(2) })
        contentDescription = rotulo
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
    }

    /** Pílula pequena do cartão do canal (multi tela, áudio). */
    private fun pilula(icone: Int, rotulo: String, marcada: Boolean, contorno: Boolean = false, aoTocar: () -> Unit) = texto(14f, negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER_VERTICAL; maxLines = 1
        val cor = if (marcada) Ui.sobre(Ui.ACENTO) else if (contorno) Ui.ACENTO_CLARO else Ui.TEXTO
        setTextColor(cor)
        setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, 0, 0); compoundDrawablePadding = dp(8)
        compoundDrawableTintList = Ui.tingir(if (marcada) cor else Ui.ACENTO_CLARO)
        background = when {
            marcada -> Ui.fundo(Ui.ACENTO, 10f, context)
            contorno -> Ui.fundo(Ui.ACENTO_SUAVE, 10f, context, Ui.ACENTO)
            else -> Ui.fundo(Ui.CARTAO_CLARO, 10f, context)
        }
        setPadding(dp(12), dp(8), dp(14), dp(8))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) }
    }

    /** Chip dos extras: aberto é cheio (ciano); destaque (favorito, timer ligado) é dourado. */
    private fun chipExtra(icone: Int, rotulo: String, aberto: Boolean = false, destaque: Boolean = false, seta: Boolean = false, aoTocar: () -> Unit) = texto(15f, negrito = true).apply {
        text = rotulo; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
        setTextColor(if (aberto) Ui.sobre(Ui.ACENTO) else Ui.TEXTO)
        val corIcone = if (aberto) Ui.sobre(Ui.ACENTO) else if (destaque) Ui.OURO else Ui.ACENTO_CLARO
        setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, if (seta) (if (aberto) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down) else 0, 0)
        compoundDrawablePadding = dp(8)
        compoundDrawablesRelative.forEachIndexed { i, d -> d?.setTint(if (i == 2) (if (aberto) corIcone else Ui.SECUNDARIO) else corIcone) }
        background = when {
            aberto -> Ui.fundo(Ui.ACENTO, 22f, context)
            destaque -> Ui.fundo(0x26FBBF24, 22f, context, 0x99B7891F.toInt())
            else -> Ui.fundo(Ui.CARTAO_FORTE, 22f, context, Ui.BORDA)
        }
        setPadding(dp(14), dp(11), dp(12), dp(11))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
    }

    private fun caixaDePainel(titulo: String?, conteudo: LinearLayout.() -> Unit) {
        corpo.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.fundo(Ui.CARTAO_FORTE, 16f, context, Ui.BORDA)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            if (titulo != null) addView(tituloDePainel(titulo))
            conteudo()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun tituloDePainel(t: String) = texto(13f, Ui.SECUNDARIO, negrito = true).apply { text = t; setPadding(0, 0, 0, dp(6)) }

    private fun itemDeLista(rotulo: String, detalhe: String?, marcada: Boolean, aoTocar: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = Ui.fundo(if (marcada) Ui.ACENTO else Color.TRANSPARENT, 10f, context)
        setPadding(dp(12), dp(11), dp(12), dp(11))
        val cor = if (marcada) Ui.sobre(Ui.ACENTO) else 0xFFE5E7EB.toInt()
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(texto(15f, cor, negrito = marcada).apply { text = rotulo; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (!detalhe.isNullOrBlank()) addView(texto(12f, if (marcada) cor else Ui.SECUNDARIO).apply { text = detalhe; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; alpha = if (marcada) 0.75f else 1f })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (marcada) addView(img(R.drawable.ic_check, cor), LinearLayout.LayoutParams(dp(20), dp(20)))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }
    }

    private fun quadrado(rotulo: String, marcado: Boolean, aoTocar: () -> Unit) = texto(14f, if (marcado) Ui.sobre(Ui.ACENTO) else Ui.TEXTO, negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER
        background = Ui.fundo(if (marcado) Ui.ACENTO else Ui.CARTAO_CLARO, 10f, context)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
    }

    /** Ação do controle do filme. */
    private fun acao(icone: Int, rotulo: String, ativa: Boolean = false, aoTocar: () -> Unit) = texto(14f, if (ativa) Ui.sobre(Ui.ACENTO) else 0xFFD1D5DB.toInt(), negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER_VERTICAL; maxLines = 1
        setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, 0, 0); compoundDrawableTintList = Ui.tingir(if (ativa) Ui.sobre(Ui.ACENTO) else Ui.SECUNDARIO); compoundDrawablePadding = dp(7)
        background = Ui.fundo(if (ativa) Ui.ACENTO else Ui.CARTAO_FORTE, 14f, context, if (ativa) Ui.ACENTO else Ui.BORDA)
        setPadding(dp(12), dp(10), dp(14), dp(10))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
    }

    private fun chip(rotulo: String, marcado: Boolean = false, aoTocar: () -> Unit) = texto(14f, if (marcado) Ui.sobre(Ui.ACENTO) else Ui.TEXTO, negrito = true).apply {
        text = rotulo; maxLines = 1
        background = Ui.fundo(if (marcado) Ui.ACENTO else Ui.CARTAO_FORTE, 18f, context, if (marcado) Ui.ACENTO else Ui.BORDA)
        setPadding(dp(14), dp(9), dp(14), dp(9))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(8), 0) }
    }

    /** Opção grande do som (ícone em cima, texto embaixo). */
    private fun opcaoGrande(icone: Int, rotulo: String, marcada: Boolean, cor: Int, aoTocar: () -> Unit) = texto(14f, if (marcada) Ui.sobre(cor) else Ui.SECUNDARIO, negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER; maxLines = 2
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, icone, 0, 0); compoundDrawableTintList = Ui.tingir(if (marcada) Ui.sobre(cor) else Ui.SECUNDARIO); compoundDrawablePadding = dp(6)
        background = Ui.fundo(if (marcada) cor else Ui.CARTAO_FORTE, 16f, context, if (marcada) cor else Ui.BORDA)
        setPadding(dp(6), dp(16), dp(6), dp(14))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8); topMargin = dp(10) }
    }

    private fun passo(rotulo: String, marcado: Boolean, fraco: Boolean = false, pequeno: Boolean = false, aoTocar: () -> Unit) =
        texto(if (pequeno) 13f else 15f, if (marcado) Ui.sobre(Ui.ACENTO) else if (fraco) Ui.SECUNDARIO else Ui.TEXTO, negrito = !fraco).apply {
        text = rotulo; gravity = Gravity.CENTER; maxLines = 1
        background = Ui.fundo(if (marcado) Ui.ACENTO else 0x66000000, 10f, context, if (marcado) Ui.ACENTO else Ui.BORDA)
        setPadding(dp(2), dp(if (pequeno) 8 else 11), dp(2), dp(if (pequeno) 8 else 11))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
    }

    private fun nav(icone: Int, rotulo: String, marcado: Boolean = false, aoTocar: () -> Unit) = texto(13f, if (marcado) Ui.ACENTO_CLARO else Ui.SECUNDARIO, negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, icone, 0, 0); compoundDrawableTintList = Ui.tingir(if (marcado) Ui.ACENTO_CLARO else Ui.TEXTO); compoundDrawablePadding = dp(4)
        background = Ui.fundo(if (marcado) Ui.ACENTO_SUAVE else Color.TRANSPARENT, 14f, context)
        setPadding(dp(4), dp(10), dp(4), dp(8))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }

    private fun ferramenta(icone: Int, rotulo: String, marcada: Boolean = false, aoTocar: () -> Unit) = texto(16f, if (marcada) Ui.sobre(Ui.ACENTO) else Ui.TEXTO, negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER
        setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, 0, 0); compoundDrawableTintList = Ui.tingir(if (marcada) Ui.sobre(Ui.ACENTO) else Ui.ACENTO_CLARO); compoundDrawablePadding = dp(10)
        background = Ui.fundo(if (marcada) Ui.ACENTO else Ui.CARTAO_FORTE, 18f, context, if (marcada) Ui.ACENTO else Ui.BORDA)
        setPadding(dp(16), 0, dp(16), 0)
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(62))
    }

    /** A tecla comprida de volume ou de canal: cima, o meio e baixo. */
    private fun balanca(icCima: Int, icMeio: Int, rotuloMeio: String, icBaixo: Int, meioMarcado: Boolean = false,
                        cima: () -> Unit, meio: (() -> Unit)?, baixo: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        background = Ui.fundo(Ui.CARTAO_FORTE, 40f, context, Ui.BORDA)
        setPadding(0, dp(4), 0, dp(4))
        fun parte(icone: Int, acao: (() -> Unit)?, rotulo: String? = null, cor: Int = Ui.TEXTO) = texto(12f, Ui.SECUNDARIO, negrito = true).apply {
            gravity = Gravity.CENTER
            if (rotulo != null) { text = rotulo; compoundDrawablePadding = dp(2) }
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, icone, 0, 0)
            compoundDrawableTintList = Ui.tingir(cor)
            setPadding(dp(22), dp(16), dp(22), dp(16))
            if (acao != null) { Ui.tocavel(this); setOnClickListener { vibrar(it); acao() } }
        }
        addView(parte(icCima, cima))
        addView(parte(icMeio, meio, rotuloMeio, if (meioMarcado) 0xFFF87171.toInt() else Ui.ACENTO_CLARO))
        addView(parte(icBaixo, baixo))
    }

    private fun botaoLargo(rotulo: String, icone: Int, primario: Boolean = false, aoTocar: () -> Unit) = texto(16f, if (primario) Ui.sobre(Ui.ACENTO) else Ui.TEXTO, negrito = true).apply {
        text = rotulo; gravity = Gravity.CENTER
        if (icone != 0) { setCompoundDrawablesRelativeWithIntrinsicBounds(icone, 0, 0, 0); compoundDrawableTintList = Ui.tingir(if (primario) Ui.sobre(Ui.ACENTO) else Ui.ACENTO_CLARO); compoundDrawablePadding = dp(10) }
        background = if (primario) Ui.fundo(Ui.ACENTO, 18f, context) else Ui.fundo(Ui.CARTAO_FORTE, 18f, context, Ui.BORDA)
        setPadding(dp(18), dp(15), dp(18), dp(15))
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    }

    private fun campo(dica: String, tipo: Int) = EditText(this).apply {
        hint = dica; inputType = tipo; isSingleLine = true
        setTextColor(Ui.TEXTO); setHintTextColor(Ui.FRACO); textSize = 16f
        background = Ui.fundo(0x66000000, 12f, context, Ui.BORDA)
        setPadding(dp(14), dp(13), dp(14), dp(13))
    }
}

/** Linha que quebra: os filhos vão um ao lado do outro e descem quando acaba o espaço. */
internal class FlowLayout(context: android.content.Context, private val espaco: Int) : ViewGroup(context) {
    override fun onMeasure(larguraSpec: Int, alturaSpec: Int) {
        val largura = MeasureSpec.getSize(larguraSpec)
        var x = 0; var y = 0; var alturaDaLinha = 0
        for (i in 0 until childCount) {
            val f = getChildAt(i)
            if (f.visibility == GONE) continue
            measureChild(f, MeasureSpec.makeMeasureSpec(largura, MeasureSpec.AT_MOST), alturaSpec)
            if (x > 0 && x + f.measuredWidth > largura) { x = 0; y += alturaDaLinha + espaco; alturaDaLinha = 0 }
            x += f.measuredWidth + espaco
            alturaDaLinha = maxOf(alturaDaLinha, f.measuredHeight)
        }
        setMeasuredDimension(largura, y + alturaDaLinha)
    }

    override fun onLayout(mudou: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val largura = r - l
        var x = 0; var y = 0; var alturaDaLinha = 0
        for (i in 0 until childCount) {
            val f = getChildAt(i)
            if (f.visibility == GONE) continue
            if (x > 0 && x + f.measuredWidth > largura) { x = 0; y += alturaDaLinha + espaco; alturaDaLinha = 0 }
            f.layout(x, y, x + f.measuredWidth, y + f.measuredHeight)
            x += f.measuredWidth + espaco
            alturaDaLinha = maxOf(alturaDaLinha, f.measuredHeight)
        }
    }

    override fun generateDefaultLayoutParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
}
