package br.com.saimo.tv.celular

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.R
import br.com.saimo.tv.semDerrubar
import kotlinx.coroutines.launch

/**
 * Saimo Connect no celular: achar a TV, parear com o código que ela mostra e
 * usar como controle remoto (setas, OK, voltar, volume, canal, números,
 * teclado), levar a TV a uma tela, ouvir o som dela no fone e sincronizar
 * favoritos e onde parou com ela.
 */
@UnstableApi
class RemotoActivity : AppCompatActivity(), ConnectCliente.Ouvinte {

    private lateinit var corpo: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConnectCliente.iniciar(this)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FUNDO) }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()); v.setPadding(0, b.top, 0, b.bottom); insets
        }
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(10), dp(16), dp(6)) }
        topo.addView(icone(R.drawable.ic_arrow_back, getString(R.string.celular_voltar), 48) { finish() })
        topo.addView(Ui.texto(this, 24f, negrito = true).apply { text = getString(R.string.celular_connect_titulo); setPadding(dp(6), 0, 0, 0) })
        raiz.addView(topo)
        corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(24)) }
        raiz.addView(ScrollView(this).apply { addView(corpo) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(raiz)
        if (ConnectCliente.encontradas.isEmpty() && !ConnectCliente.conectado) ConnectCliente.procurar()
    }

    override fun onResume() { super.onResume(); ConnectCliente.assinar(this); montar() }
    override fun onPause() { super.onPause(); ConnectCliente.cancelar(this) }

    override fun aoMudar() = montar()

    override fun aoPedirTexto(dica: String, valor: String) = pedirTexto(dica, valor)

    // ---------- telas ----------

    private fun montar() {
        corpo.removeAllViews()
        when (ConnectCliente.situacao) {
            ConnectCliente.Situacao.CONECTADO -> montarControle()
            ConnectCliente.Situacao.PEDINDO_CODIGO -> montarCodigo()
            else -> montarBusca()
        }
    }

    private fun montarBusca() {
        val conectando = ConnectCliente.situacao == ConnectCliente.Situacao.CONECTANDO
        corpo.addView(Ui.texto(this, 15f, Ui.SECUNDARIO).apply {
            text = getString(if (conectando) R.string.celular_connect_conectando else R.string.celular_connect_dica)
            setPadding(0, dp(4), 0, dp(14))
        })
        for (tv in ConnectCliente.encontradas.values) {
            corpo.addView(cartao(R.drawable.ic_live_tv, tv.nome, tv.ip + if (tv.versao.isNotBlank()) " · ${tv.versao}" else "") { ConnectCliente.conectar(tv) })
        }
        if (ConnectCliente.procurando) corpo.addView(Ui.texto(this, 14f, Ui.ACENTO).apply { text = getString(R.string.celular_connect_procurando); setPadding(0, dp(10), 0, 0) })
        else corpo.addView(botao(getString(R.string.celular_connect_procurar)) { ConnectCliente.procurar() })
        corpo.addView(botao(getString(R.string.celular_connect_ip)) {
            pedirCampo(getString(R.string.celular_connect_ip), "192.168.1.20", InputType.TYPE_CLASS_PHONE) { ip ->
                lifecycleScope.launch(semDerrubar) {
                    val tv = ConnectCliente.testarIp(ip)
                    if (tv != null) ConnectCliente.conectar(tv) else Toast.makeText(this@RemotoActivity, R.string.celular_connect_nao_achou, Toast.LENGTH_LONG).show()
                }
            }
        })
        corpo.addView(Ui.texto(this, 13f, Ui.FRACO).apply { text = getString(R.string.celular_connect_requisitos); setPadding(0, dp(18), 0, 0) })
    }

    private fun montarCodigo() {
        corpo.addView(Ui.texto(this, 17f).apply { text = getString(R.string.celular_connect_codigo_dica); setPadding(0, dp(10), 0, dp(14)) })
        ConnectCliente.codigo?.let { c -> corpo.addView(Ui.texto(this, 40f, Ui.ACENTO, negrito = true).apply { text = c; gravity = Gravity.CENTER }) }
        corpo.addView(botao(getString(R.string.celular_connect_digitar_codigo)) {
            pedirCampo(getString(R.string.celular_connect_digitar_codigo), "0000", InputType.TYPE_CLASS_NUMBER) { ConnectCliente.confirmarCodigo(it) }
        })
        corpo.addView(botao(getString(android.R.string.cancel)) { ConnectCliente.desconectar() })
    }

    private fun montarControle() {
        val tv = ConnectCliente.tv ?: return
        // Primeira vez com esta TV: pergunta se sincroniza.
        if (ConnectCliente.sincronizaCom(tv.id) == null) perguntarSincronia(tv)

        val tela = ConnectCliente.telas().firstOrNull()
        corpo.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(Ui.CARTAO, 14f, context); setPadding(dp(14), dp(12), dp(8), dp(12))
            val textos = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            textos.addView(Ui.texto(context, 16f, negrito = true).apply { text = tv.nome })
            textos.addView(Ui.texto(context, 13f, Ui.SECUNDARIO).apply {
                text = tela?.let { listOf(it.optString("channel"), it.optString("program")).filter { s -> s.isNotBlank() }.joinToString(" · ") }
                    ?.ifBlank { null } ?: getString(R.string.celular_connect_conectado)
            })
            addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(icone(R.drawable.ic_close, getString(R.string.celular_connect_desconectar), 40) { ConnectCliente.desconectar() })
        })

        // Setas e OK.
        val cruz = GridLayout(this).apply { columnCount = 3; rowCount = 3 }
        fun celula(v: View?, linha: Int, coluna: Int) = cruz.addView(v ?: View(this), GridLayout.LayoutParams(GridLayout.spec(linha), GridLayout.spec(coluna)).apply { width = dp(84); height = dp(84) })
        celula(tecla(R.drawable.ic_arrow_up, "UP"), 0, 1)
        celula(tecla(R.drawable.ic_arrow_back, "LEFT"), 1, 0)
        celula(Ui.texto(this, 18f, Ui.FUNDO, negrito = true).apply {
            text = "OK"; gravity = Gravity.CENTER; background = Ui.fundo(Ui.ACENTO, 42f, context)
            Ui.tocavel(this); setOnClickListener { vibrar(it); ConnectCliente.tecla("OK") }
        }, 1, 1)
        celula(tecla(R.drawable.ic_arrow_back, "RIGHT").apply { rotation = 180f }, 1, 2)
        celula(tecla(R.drawable.ic_arrow_down, "DOWN"), 2, 1)
        corpo.addView(cruz, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(18) })

        corpo.addView(fileira(
            pilula(R.drawable.ic_arrow_back, getString(R.string.celular_connect_voltar)) { ConnectCliente.tecla("BACK") },
            pilula(R.drawable.ic_home, getString(R.string.celular_connect_inicio)) { ConnectCliente.tecla("HOME") },
            pilula(R.drawable.ic_more, getString(R.string.celular_connect_menu)) { ConnectCliente.tecla("MENU") },
        ))
        corpo.addView(fileira(
            pilula(R.drawable.ic_arrow_down, getString(R.string.celular_connect_vol_menos)) { ConnectCliente.volume(-1) },
            pilula(R.drawable.ic_block, getString(R.string.celular_connect_mudo)) { ConnectCliente.mudo(true) },
            pilula(R.drawable.ic_arrow_up, getString(R.string.celular_connect_vol_mais)) { ConnectCliente.volume(1) },
        ))
        corpo.addView(fileira(
            pilula(R.drawable.ic_arrow_down, getString(R.string.celular_connect_canal_menos)) { ConnectCliente.tecla("CH_DOWN") },
            pilula(R.drawable.ic_history, getString(R.string.celular_connect_anterior)) { ConnectCliente.anterior() },
            pilula(R.drawable.ic_arrow_up, getString(R.string.celular_connect_canal_mais)) { ConnectCliente.tecla("CH_UP") },
        ))
        corpo.addView(fileira(
            pilula(R.drawable.ic_play, getString(R.string.celular_connect_pausar)) { ConnectCliente.pausar() },
            pilula(R.drawable.ic_star, getString(R.string.celular_connect_favorito)) { ConnectCliente.favorito() },
            pilula(R.drawable.ic_swap, getString(R.string.celular_connect_fonte)) { ConnectCliente.fonte(1) },
        ))
        corpo.addView(fileira(
            pilula(R.drawable.ic_dialpad, getString(R.string.celular_connect_numeros)) { teclado() },
            pilula(R.drawable.ic_search, getString(R.string.celular_connect_digitar)) { pedirTexto(getString(R.string.celular_connect_digitar), "") },
            pilula(R.drawable.ic_timer, getString(R.string.celular_connect_timer)) { escolherTimer() },
        ))

        secao(getString(R.string.celular_connect_abrir_na_tv))
        val telasDaTv = listOf("inicio" to R.string.celular_connect_t_inicio, "aovivo" to R.string.celular_aba_tv, "ondemand" to R.string.celular_connect_t_ondemand,
            "eventos" to R.string.celular_eventos, "radios" to R.string.celular_radios, "busca" to R.string.celular_buscar,
            "perfis" to R.string.celular_connect_t_perfis, "ajustes" to R.string.celular_ajustes)
        telasDaTv.chunked(3).forEach { grupo ->
            corpo.addView(fileira(*grupo.map { (tela, nome) -> pilula(0, getString(nome)) { ConnectCliente.abrir(tela) } }.toTypedArray()))
        }

        // Som da TV no fone.
        secao(getString(R.string.celular_som_titulo_curto))
        val ligadoEm = SomDaTv.telaAtual
        val multi = ConnectCliente.telas().size > 1
        corpo.addView(fileira(*buildList {
            add(pilula(0, getString(if (multi) R.string.celular_som_tela1 else R.string.celular_som_ouvir), marcada = ligadoEm == "0") { ligarSom("0") })
            if (multi) add(pilula(0, getString(R.string.celular_som_tela2), marcada = ligadoEm == "1") { ligarSom("1") })
            add(pilula(0, getString(R.string.celular_som_desligar), marcada = ligadoEm == null) { SomDaTv.parar(this@RemotoActivity); montar() })
        }.toTypedArray()))
        corpo.addView(Ui.texto(this, 13f, Ui.SECUNDARIO).apply {
            text = getString(R.string.celular_som_atraso, SomDaTv.atrasoFone(context)); setPadding(0, dp(10), 0, 0); tag = "atraso"
        })
        corpo.addView(SeekBar(this).apply {
            max = 1000; progress = SomDaTv.atrasoFone(context) + 500
            progressTintList = Ui.tingir(Ui.ACENTO); thumbTintList = Ui.tingir(Ui.ACENTO)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, deUsuario: Boolean) {
                    if (!deUsuario) return
                    val ms = ((v - 500) / 10) * 10
                    SomDaTv.definirAtrasoFone(context, ms)
                    corpo.findViewWithTag<TextView>("atraso")?.text = getString(R.string.celular_som_atraso, ms)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        })

        secao(getString(R.string.celular_connect_sincronia))
        val sinc = ConnectCliente.sincronizaCom(tv.id) == true
        corpo.addView(cartao(R.drawable.ic_swap, getString(if (sinc) R.string.celular_connect_sinc_ligada else R.string.celular_connect_sinc_desligada),
            getString(R.string.celular_connect_sinc_dica)) { ConnectCliente.escolherSincronia(tv.id, !sinc) })
    }

    private fun ligarSom(tela: String) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        SomDaTv.ligar(this, tela)
        montar()
    }

    private fun perguntarSincronia(tv: ConnectCliente.Tv) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(getString(R.string.celular_connect_sinc_pergunta, tv.nome))
            .setMessage(R.string.celular_connect_sinc_dica)
            .setPositiveButton(R.string.celular_connect_sinc_sim) { _, _ -> ConnectCliente.escolherSincronia(tv.id, true) }
            .setNegativeButton(R.string.celular_connect_sinc_nao) { _, _ -> ConnectCliente.escolherSincronia(tv.id, false) }
            .setCancelable(false)
            .show()
    }

    private fun teclado() {
        val grade = GridLayout(this).apply { columnCount = 3; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        val dialogo = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setView(grade)
            .setNegativeButton(R.string.celular_fechar, null).create()
        (listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "")).forEach { n ->
            grade.addView(if (n.isEmpty()) View(this) else Ui.texto(this, 24f, negrito = true).apply {
                text = n; gravity = Gravity.CENTER; background = Ui.fundo(Ui.CARTAO, 30f, context)
                Ui.tocavel(this); setOnClickListener { vibrar(it); ConnectCliente.tecla(n) }
            }, GridLayout.LayoutParams().apply { width = dp(72); height = dp(60); setMargins(dp(6), dp(6), dp(6), dp(6)) })
        }
        dialogo.show()
    }

    private fun escolherTimer() {
        val opcoes = listOf(0, 15, 30, 60, 90, 120)
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.celular_connect_timer)
            .setItems(opcoes.map { if (it == 0) getString(R.string.celular_connect_timer_desligar) else "$it min" }.toTypedArray()) { _, i -> ConnectCliente.timer(opcoes[i]) }
            .show()
    }

    private fun pedirTexto(dica: String, valor: String) =
        pedirCampo(dica, dica, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, valor) { ConnectCliente.texto(it) }

    private fun pedirCampo(titulo: String, dica: String, tipo: Int, valor: String = "", aoConfirmar: (String) -> Unit) {
        val campo = EditText(this).apply { hint = dica; inputType = tipo; setText(valor); setSelection(valor.length) }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(titulo).setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(campo, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton(R.string.celular_enviar) { _, _ -> campo.text.toString().trim().takeIf { it.isNotEmpty() }?.let(aoConfirmar) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        campo.requestFocus()
    }

    // ---------- peças ----------

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())

    private fun vibrar(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

    private fun tecla(icone: Int, codigo: String) = ImageView(this).apply {
        setImageResource(icone); imageTintList = Ui.tingir(Ui.TEXTO)
        val p = dp(24); setPadding(p, p, p, p)
        background = Ui.fundo(Ui.CARTAO, 42f, context)
        contentDescription = codigo
        Ui.tocavel(this); setOnClickListener { vibrar(it); ConnectCliente.tecla(codigo) }
    }

    private fun icone(res: Int, descricao: String, tamanho: Int, aoTocar: () -> Unit) = ImageView(this).apply {
        setImageResource(res); imageTintList = Ui.tingir(Ui.TEXTO); contentDescription = descricao
        val p = dp(10); setPadding(p, p, p, p)
        Ui.tocavel(this); setOnClickListener { aoTocar() }
        layoutParams = LinearLayout.LayoutParams(dp(tamanho), dp(tamanho))
    }

    private fun pilula(icone: Int, texto: String, marcada: Boolean = false, aoTocar: () -> Unit) = Ui.texto(this, 13f, if (marcada) Ui.FUNDO else Ui.TEXTO, negrito = true).apply {
        text = texto; gravity = Gravity.CENTER; maxLines = 2
        background = Ui.fundo(if (marcada) Ui.ACENTO else Ui.CARTAO, 16f, context)
        setPadding(dp(8), dp(12), dp(8), dp(12))
        if (icone != 0) { setCompoundDrawablesRelativeWithIntrinsicBounds(0, icone, 0, 0); compoundDrawableTintList = Ui.tingir(if (marcada) Ui.FUNDO else Ui.ACENTO); compoundDrawablePadding = dp(4) }
        Ui.tocavel(this); setOnClickListener { vibrar(it); aoTocar() }
    }

    private fun fileira(vararg itens: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(10), 0, 0)
        itens.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
    }

    private fun botao(texto: String, aoTocar: () -> Unit) = Ui.texto(this, 15f, negrito = true).apply {
        text = texto; gravity = Gravity.CENTER
        background = Ui.fundo(Ui.CARTAO, 22f, context)
        setPadding(dp(16), dp(13), dp(16), dp(13))
        Ui.tocavel(this); setOnClickListener { aoTocar() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
    }

    private fun cartao(icone: Int, titulo: String, detalhe: String, aoTocar: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = Ui.fundo(Ui.CARTAO, 14f, context); setPadding(dp(14), dp(14), dp(14), dp(14))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        Ui.tocavel(this); setOnClickListener { aoTocar() }
        addView(ImageView(context).apply { setImageResource(icone); imageTintList = Ui.tingir(Ui.ACENTO) }, LinearLayout.LayoutParams(dp(26), dp(26)))
        val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        t.addView(Ui.texto(context, 15f, negrito = true).apply { text = titulo })
        if (detalhe.isNotBlank()) t.addView(Ui.texto(context, 12f, Ui.SECUNDARIO).apply { text = detalhe })
        addView(t)
    }

    private fun secao(texto: String) = corpo.addView(Ui.texto(this, 15f, Ui.ACENTO, negrito = true).apply {
        text = texto.uppercase(); setPadding(0, dp(24), 0, 0); letterSpacing = 0.06f
    })
}
