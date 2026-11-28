package br.com.saimo.tv.celular

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import androidx.lifecycle.lifecycleScope
import br.com.saimo.tv.Conta
import br.com.saimo.tv.R
import br.com.saimo.tv.semDerrubar
import kotlinx.coroutines.launch

/**
 * Conta Saimo no celular, com tudo do app antigo: entrar com e-mail e senha,
 * criar conta, esqueci a senha (código no e-mail), trocar a senha,
 * sincronizar agora, entrar numa TV (o código ou o QR dela, que abre aqui
 * pelo link …/conectar?c=ABCD2345), sair e apagar a conta.
 */
class CelularContaActivity : TelaCelular() {

    companion object {
        const val EXTRA_CODIGO = "codigoTv"
        fun abrir(c: Context, codigoTv: String? = null) =
            c.startActivity(Intent(c, CelularContaActivity::class.java).putExtra(EXTRA_CODIGO, codigoTv))
    }

    private var criando = false
    private var recuperando = false
    private var codigoEnviado = false
    private var trocandoSenha = false
    private var ocupado = false
    private var aviso: Pair<String, Boolean>? = null
    private var email = ""
    private var senha = ""
    private var codigo = ""
    private var senhaNova = ""
    private var codigoTv = ""
    private val ouvinte: (Conta.Estado) -> Unit = { runOnUiThread { refazer() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        codigoTv = (intent.getStringExtra(EXTRA_CODIGO) ?: intent.data?.toString()?.let { Conta.codigoDoQr(it) })
            ?.let { if (it.length == 8) it.take(4) + "-" + it.drop(4) else it }.orEmpty()
        super.onCreate(savedInstanceState)
        titulo(getString(R.string.celular_conta), getString(R.string.celular_ct_sub))
        Conta.assinar(ouvinte)
    }

    override fun onDestroy() { Conta.cancelar(ouvinte); super.onDestroy() }

    private fun guardar(e: EditText, f: (String) -> Unit) = e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { f(s?.toString().orEmpty()) }
    })

    private fun tarefa(bloco: suspend () -> String?) {
        if (ocupado) return
        ocupado = true; aviso = null; refazer()
        lifecycleScope.launch(semDerrubar) {
            aviso = try { bloco()?.let { it to false } } catch (e: Exception) { (e.message ?: getString(R.string.celular_ct_erro)) to true }
            ocupado = false; refazer()
        }
    }

    override fun montar() {
        if (Conta.logado) logado() else semLogin()
        if (ocupado) carregando()
        aviso?.let { (t, erro) -> aviso(t, erro) }
    }

    private fun semLogin() {
        paragrafo(getString(R.string.celular_ct_explica))
        if (codigoTv.isNotBlank()) paragrafo(getString(R.string.celular_ct_tv_primeiro, codigoTv), Ui.ACENTO_CLARO)
        if (recuperando) { recuperar(); return }
        secao(getString(if (criando) R.string.celular_ct_criar else R.string.celular_ct_entrar))
        guardar(campo(getString(R.string.celular_ct_email), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, email)) { email = it }
        guardar(campo(getString(if (criando) R.string.celular_ct_senha_nova else R.string.celular_ct_senha),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)) { senha = it }
        botao(getString(if (criando) R.string.celular_ct_criar else R.string.celular_ct_entrar_botao)) {
            if (email.isBlank() || senha.length < (if (criando) 8 else 1)) { aviso = getString(R.string.celular_ct_preencha) to true; refazer(); return@botao }
            tarefa { Conta.entrarComSenha(email, senha, criar = criando); senha = ""; aprovarTvPendente() }
        }
        link(getString(if (criando) R.string.celular_ct_ja_tenho else R.string.celular_ct_nao_tenho)) { criando = !criando; aviso = null; senha = ""; refazer() }
        if (!criando) link(getString(R.string.celular_ct_esqueci), Ui.SECUNDARIO) { recuperando = true; codigoEnviado = false; aviso = null; refazer() }
    }

    private fun recuperar() {
        secao(getString(R.string.celular_ct_senha_nova_titulo))
        guardar(campo(getString(R.string.celular_ct_email_conta), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, email)) { email = it }
        if (codigoEnviado) {
            guardar(campo(getString(R.string.celular_ct_codigo_email), InputType.TYPE_CLASS_NUMBER, codigo)) { codigo = it }
            guardar(campo(getString(R.string.celular_ct_senha_nova), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)) { senhaNova = it }
            botao(getString(R.string.celular_ct_salvar_entrar)) {
                if (codigo.isBlank() || senhaNova.length < 8) { aviso = getString(R.string.celular_ct_preencha_codigo) to true; refazer(); return@botao }
                tarefa { Conta.definirSenha(email, codigo, senhaNova); recuperando = false; senhaNova = ""; codigo = ""; aprovarTvPendente() }
            }
            link(getString(R.string.celular_ct_outro_codigo)) { tarefa { Conta.pedirCodigoPorEmail(email); getString(R.string.celular_ct_codigo_enviado) } }
        } else {
            botao(getString(R.string.celular_ct_enviar_codigo)) {
                if (email.isBlank()) { aviso = getString(R.string.celular_ct_preencha) to true; refazer(); return@botao }
                tarefa { Conta.pedirCodigoPorEmail(email); codigoEnviado = true; getString(R.string.celular_ct_codigo_enviado) }
            }
        }
        link(getString(android.R.string.cancel), Ui.SECUNDARIO) { recuperando = false; aviso = null; refazer() }
    }

    /** Veio do QR de uma TV antes de entrar: assim que entra, aprova ela. */
    private suspend fun aprovarTvPendente(): String? {
        val c = codigoTv.takeIf { it.isNotBlank() } ?: return null
        val nome = Conta.aprovarTv(c)
        codigoTv = ""
        return getString(R.string.celular_ct_tv_ok, nome.ifBlank { "TV" })
    }

    private fun logado() {
        val e = Conta.estado
        cartao(borda = 0x664FE3D0) {
            addView(texto(18f, negrito = true).apply { text = e.email ?: getString(R.string.celular_conta) })
            addView(texto(13f, if (e.erro != null) 0xFFF87171.toInt() else Ui.SECUNDARIO).apply {
                text = when {
                    e.sincronizando -> getString(R.string.celular_ct_sincronizando)
                    e.erro != null -> e.erro
                    else -> quando(e.sincronizadaEm)
                }
                setPadding(0, dp(4), 0, 0)
            })
        }
        botao(getString(R.string.celular_ct_sincronizar), icone = R.drawable.ic_sync) {
            tarefa { Conta.sincronizar(forcar = true); Conta.estado.erro ?: getString(R.string.celular_ct_sincronizado) }
        }

        secao(getString(R.string.celular_ct_entrar_tv))
        paragrafo(getString(R.string.celular_ct_entrar_tv_dica))
        guardar(campo("ABCD-2345", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, codigoTv).apply {
            textSize = 22f; letterSpacing = 0.15f; gravity = android.view.Gravity.CENTER
        }) { codigoTv = it }
        botao(getString(R.string.celular_ct_entrar_nesta_tv), icone = R.drawable.ic_tv) {
            val c = Conta.codigoDoQr(codigoTv)
            if (c == null) { aviso = getString(R.string.celular_ct_codigo_tv_invalido) to true; refazer(); return@botao }
            tarefa { val nome = Conta.aprovarTv(c); codigoTv = ""; getString(R.string.celular_ct_tv_ok, nome.ifBlank { "TV" }) }
        }

        secao(getString(R.string.celular_ct_seguranca))
        if (trocandoSenha) {
            val atual = campo(getString(R.string.celular_ct_senha_atual), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            val nova = campo(getString(R.string.celular_ct_senha_nova), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            botao(getString(R.string.celular_ct_trocar_senha)) {
                val n = nova.text.toString()
                if (n.length < 8) { aviso = getString(R.string.celular_ct_senha_curta) to true; refazer(); return@botao }
                tarefa { Conta.trocarSenha(atual.text.toString(), n); trocandoSenha = false; getString(R.string.celular_ct_senha_trocada) }
            }
            paragrafo(getString(R.string.celular_ct_sem_senha_dica))
            link(getString(android.R.string.cancel), Ui.SECUNDARIO) { trocandoSenha = false; refazer() }
        } else item(R.drawable.ic_edit_perfil, getString(R.string.celular_ct_trocar_senha)) { trocandoSenha = true; aviso = null; refazer() }

        item(R.drawable.ic_power, getString(R.string.celular_ct_sair), getString(R.string.celular_ct_sair_d)) {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(R.string.celular_ct_sair).setMessage(R.string.celular_ct_sair_pergunta)
                .setPositiveButton(R.string.celular_ct_sair) { _, _ -> tarefa { Conta.sair(); null } }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        link(getString(R.string.celular_ct_apagar), 0xFFF87171.toInt()) {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(R.string.celular_ct_apagar).setMessage(R.string.celular_ct_apagar_pergunta)
                .setPositiveButton(R.string.celular_ct_apagar_sim) { _, _ -> tarefa { Conta.apagarConta(); getString(R.string.celular_ct_apagada) } }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    private fun quando(ms: Long): String {
        if (ms == 0L) return getString(R.string.celular_ct_nunca)
        val min = (System.currentTimeMillis() - ms) / 60_000
        return when {
            min < 1 -> getString(R.string.celular_ct_agora)
            min < 60 -> getString(R.string.celular_ct_ha_min, min)
            min < 24 * 60 -> getString(R.string.celular_ct_ha_h, min / 60)
            else -> getString(R.string.celular_ct_ha_d, min / (24 * 60))
        }
    }
}
