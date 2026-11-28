package br.com.saimo.tv.celular

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.Alvo
import br.com.saimo.tv.R

/**
 * "Transmitir": manda um canal, filme ou episódio para a TV (o app na TV, o TV
 * Box, o Mac ou o Windows) pelo Saimo Connect, como no app de sempre. Com uma TV
 * conectada vai direto; sem ela, abre uma folha com as TVs da rede (toque numa
 * e o conteúdo segue assim que parear) e o caminho para o controle.
 */
@UnstableApi
internal object TransmitirParaTv {

    sealed class Conteudo(val titulo: String) {
        class Canal(val nome: String) : Conteudo(nome)
        class Vod(val alvo: Alvo, val temporada: Int = 0, val episodio: Int = 0, val capa: String? = null, val inicioMs: Long = 0)
            : Conteudo(if (temporada > 0) "${alvo.titulo} · T$temporada E$episodio" else alvo.titulo)
    }

    /** Já conectado: envia na hora. Senão: mostra a folha. */
    fun transmitir(a: Activity, c: Conteudo) {
        if (ConnectCliente.conectado) { enviar(a, c); return }
        folha(a, c)
    }

    private fun enviar(a: Activity, c: Conteudo) {
        when (c) {
            is Conteudo.Canal -> ConnectCliente.sintonizar(c.nome)
            is Conteudo.Vod -> ConnectCliente.tocarNaTv(c.alvo.titulo, c.alvo.serie, c.alvo.letra, c.alvo.ano, c.temporada, c.episodio, c.capa, c.inicioMs)
        }
        a.runOnUiThread { Toast.makeText(a, a.getString(R.string.celular_connect_na_tv, c.titulo) + " · " + (ConnectCliente.tv?.nome ?: "TV"), Toast.LENGTH_SHORT).show() }
    }

    private fun folha(a: Activity, c: Conteudo) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dialogo = Dialog(a, android.R.style.Theme_Translucent_NoTitleBar)
        val caixa = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                val r = 24 * d; cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f); setColor(0xF7111722.toInt())
            }
            setPadding(dp(20), dp(10), dp(20), dp(22))
        }
        fun montar() {
            caixa.removeAllViews()
            caixa.addView(View(a).apply { background = GradientDrawable().apply { cornerRadius = 4 * d; setColor(0x44FFFFFF) } },
                LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
            caixa.addView(Ui.texto(a, 20f, negrito = true).apply { text = a.getString(R.string.celular_transmitir_titulo) })
            caixa.addView(Ui.texto(a, 14f, Ui.SECUNDARIO).apply { text = c.titulo; maxLines = 2; setPadding(0, dp(2), 0, dp(10)) })

            fun linha(icone: Int, titulo: String, detalhe: String?, destaque: Boolean = false, aoTocar: () -> Unit) {
                caixa.addView(LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = Ui.fundo(if (destaque) Ui.ACENTO_SUAVE else Ui.CARTAO_FORTE, 16f, a, if (destaque) Ui.ACENTO else Ui.BORDA)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    addView(ImageView(a).apply { setImageResource(icone); imageTintList = Ui.tingir(Ui.ACENTO_CLARO) }, LinearLayout.LayoutParams(dp(26), dp(26)))
                    addView(LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0)
                        addView(Ui.texto(a, 16f, negrito = true).apply { text = titulo })
                        if (detalhe != null) addView(Ui.texto(a, 12f, Ui.SECUNDARIO).apply { text = detalhe })
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    Ui.tocavel(this); setOnClickListener { dialogo.dismiss(); aoTocar() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            }

            // As TVs que o app já viu na rede (a última pareada primeiro): tocar parear e já enviar.
            val tvs = ConnectCliente.encontradas.values.toList()
            tvs.forEach { tv ->
                linha(R.drawable.ic_tv, a.getString(R.string.celular_transmitir_em, tv.nome),
                    listOfNotNull(tv.ip, tv.versao.ifBlank { null }?.let { "v$it" }).joinToString(" · "), destaque = tv == tvs.first()) {
                    Toast.makeText(a, a.getString(R.string.celular_transmitir_conectando, tv.nome), Toast.LENGTH_SHORT).show()
                    ConnectCliente.depoisDeConectar { enviar(a, c) }
                    ConnectCliente.conectar(tv)
                }
            }
            if (tvs.isEmpty()) {
                caixa.addView(Ui.texto(a, 14f, Ui.SECUNDARIO).apply {
                    text = a.getString(R.string.celular_transmitir_nenhuma); setPadding(0, dp(4), 0, dp(4)); setLineSpacing(0f, 1.15f)
                })
            }
            linha(R.drawable.ic_remote, a.getString(R.string.celular_transmitir_procurar), a.getString(R.string.celular_transmitir_procurar_d)) {
                // A busca de TVs e o pareamento ficam na gaveta do controle; o conteúdo segue quando conectar.
                ConnectCliente.depoisDeConectar { enviar(a, c) }
                a.startActivity(Intent(a, RemotoActivity::class.java))
            }
            caixa.addView(Ui.texto(a, 15f, Ui.SECUNDARIO, negrito = true).apply {
                text = a.getString(R.string.celular_cancelar); gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0)
                Ui.tocavel(this); setOnClickListener { dialogo.dismiss() }
            })
        }
        montar()
        // As TVs que a busca achar depois da folha aberta entram na lista na hora.
        val ouvinte = object : ConnectCliente.Ouvinte { override fun aoMudar() { a.runOnUiThread { if (dialogo.isShowing) montar() } } }
        ConnectCliente.assinar(ouvinte)
        dialogo.setOnDismissListener { ConnectCliente.cancelar(ouvinte) }
        dialogo.setContentView(caixa, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialogo.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND); setDimAmount(0.5f)
            setWindowAnimations(R.style.Animacao_Gaveta)
        }
        dialogo.setCanceledOnTouchOutside(true)
        // Procura TVs enquanto a folha está aberta.
        if (ConnectCliente.encontradas.isEmpty() && !ConnectCliente.procurando) ConnectCliente.procurar()
        dialogo.show()
    }
}
