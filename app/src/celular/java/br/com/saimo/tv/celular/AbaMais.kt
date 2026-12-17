package br.com.saimo.tv.celular

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.AcessibilidadeActivity
import br.com.saimo.tv.AddonsTela
import br.com.saimo.tv.AjustesActivity
import br.com.saimo.tv.BuscaActivity
import br.com.saimo.tv.Conta
import br.com.saimo.tv.ContaTela
import br.com.saimo.tv.DoacaoActivity
import br.com.saimo.tv.GuideActivity
import br.com.saimo.tv.MinhasListasTela
import br.com.saimo.tv.NovelinhasActivity
import br.com.saimo.tv.Perfis
import br.com.saimo.tv.PerfisActivity
import br.com.saimo.tv.R
import br.com.saimo.tv.RadiosActivity

/**
 * Tudo o que não cabe nas abas: buscar, guia, eventos, rádios, novelinhas,
 * perfis, conta, listas, addons, acessibilidade e ajustes. Por enquanto várias
 * dessas telas são as do TV Box, que no celular funcionam pelo toque.
 */
@UnstableApi
internal class AbaMais(private val tela: AppCompatActivity, private val escolherArquivo: (String?) -> Unit) {

    val vista: View by lazy { montarVista() }
    private lateinit var lista: LinearLayout

    fun aoAbrir() = montarItens()

    private fun montarVista(): View {
        val c = tela
        val rolagem = ScrollView(c)
        lista = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, Ui.dp(c, 16f)) }
        rolagem.addView(lista)
        montarItens()
        return rolagem
    }

    private fun montarItens() {
        val c = tela
        lista.removeAllViews()
        lista.addView(Ui.texto(c, 26f, negrito = true).apply {
            text = c.getString(R.string.celular_mais)
            setPadding(Ui.dp(c, 20f), Ui.dp(c, 14f), Ui.dp(c, 20f), Ui.dp(c, 10f))
        })
        if (!br.com.saimo.tv.BuildConfig.LOJA) apoie()
        val perfil = Perfis.ativo()
        item(R.drawable.ic_edit_perfil, c.getString(R.string.celular_perfil, perfil.nome), c.getString(R.string.celular_perfil_trocar)) {
            PerfisActivity.abrir(c)
        }
        item(R.drawable.ic_sync, c.getString(R.string.celular_conta),
            if (Conta.logado) c.getString(R.string.celular_conta_logada) else c.getString(R.string.celular_conta_entrar)) {
            ContaTela.abrir(c) { montarItens() }
        }
        item(R.drawable.ic_remote, c.getString(R.string.celular_connect_mais), c.getString(R.string.celular_connect_mais_dica)) {
            c.startActivity(Intent(c, RemotoActivity::class.java))
        }
        separador()
        item(R.drawable.ic_search, c.getString(R.string.celular_buscar), null) { BuscaActivity.abrir(c) }
        item(R.drawable.ic_guide, "Canais regionais", br.com.saimo.tv.CanaisRegionais.modo(c).titulo) {
            br.com.saimo.tv.CanaisRegionais.abrir(c) { aoAbrir() }
        }
        item(R.drawable.ic_guide, "Guias e listas editadas", "${br.com.saimo.tv.PersonalizadoNaConta.epgs().size} guias · ${br.com.saimo.tv.PersonalizadoNaConta.editadas().size} listas") {
            br.com.saimo.tv.GuiasEListasTela.abrir(c) { aoAbrir() }
        }
        item(R.drawable.ic_guide, c.getString(R.string.guide), null) { c.startActivity(Intent(c, GuideActivity::class.java)) }
        if (br.com.saimo.tv.OnDemandFiltro.eventosVisiveis(c)) item(R.drawable.ic_football, c.getString(R.string.celular_eventos), null) { c.startActivity(Intent(c, CelularEventosActivity::class.java)) }
        item(R.drawable.ic_radio, c.getString(R.string.celular_radios), null) { c.startActivity(Intent(c, RadiosActivity::class.java)) }
        item(R.drawable.ic_theater_comedy, c.getString(R.string.celular_novelinhas), null) { NovelinhasActivity.abrir(c) }
        separador()
        val ocultos = CanaisDaPessoa.ocultos(c)
        if (ocultos.isNotEmpty()) item(R.drawable.ic_block, c.getString(R.string.celular_canais_ocultos), c.getString(R.string.celular_canais_ocultos_dica, ocultos.size)) {
            mostrarOcultos()
        }
        item(R.drawable.ic_list, c.getString(R.string.celular_minhas_listas), null) {
            MinhasListasTela.mostrar(c, escolherArquivo) { montarItens() }
        }
        if (!br.com.saimo.tv.BuildConfig.LOJA) item(R.drawable.ic_apps, c.getString(R.string.celular_addons), null) { AddonsTela.abrir(c) }
        item(R.drawable.ic_brightness, c.getString(R.string.celular_acessibilidade), null) { AcessibilidadeActivity.abrir(c) }
        item(R.drawable.ic_settings, c.getString(R.string.celular_ajustes), null) { c.startActivity(Intent(c, AjustesActivity::class.java)) }
    }

    /** O Apoie no topo, em destaque (degradê do coração), como no app de sempre. */
    private fun apoie() {
        val c = tela
        lista.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFFF4D8D.toInt(), 0xFFA855F7.toInt(), 0xFF3B82F6.toInt())).apply { cornerRadius = Ui.dp(c, 18f).toFloat() }
            setPadding(Ui.dp(c, 12f), Ui.dp(c, 14f), Ui.dp(c, 14f), Ui.dp(c, 14f))
            Ui.tocavel(this); setOnClickListener { c.startActivity(Intent(c, DoacaoActivity::class.java)) }
            addView(BotaoApoie.criar(c))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 8f), 0, Ui.dp(c, 8f), 0)
                addView(Ui.texto(c, 17f, negrito = true).apply { text = c.getString(R.string.celular_apoie) })
                addView(Ui.texto(c, 13f, 0xE6FFFFFF.toInt()).apply { text = c.getString(R.string.celular_apoie_dica) })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageView(c).apply { setImageResource(R.drawable.ic_chevron_right); imageTintList = Ui.tingir(Ui.TEXTO) },
                LinearLayout.LayoutParams(Ui.dp(c, 20f), Ui.dp(c, 20f)))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(c, 16f); marginEnd = Ui.dp(c, 16f); topMargin = Ui.dp(c, 4f); bottomMargin = Ui.dp(c, 6f)
        })
    }

    /** Linha como no TV Box: cartão escuro translúcido, ícone num quadrado ciano. */
    /** Os canais ocultos: um toque devolve à lista. */
    private fun mostrarOcultos() {
        val c = tela
        val ocultos = CanaisDaPessoa.ocultos(c).sorted()
        if (ocultos.isEmpty()) { aoAbrir(); return }
        br.com.saimo.tv.Painel.mostrar(c, c.getString(R.string.celular_canais_ocultos), ocultos.map { nome ->
            br.com.saimo.tv.Painel.Item(nome, c.getString(R.string.celular_canais_ocultos_reexibir), icone = R.drawable.ic_block) {
                CanaisDaPessoa.reexibir(c, nome)
                aoAbrir()
            }
        }, aoFechar = { aoAbrir() })
    }

    private fun item(icone: Int, titulo: String, detalhe: String?, aoTocar: () -> Unit) {
        val c = tela
        lista.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(Ui.CARTAO, 16f, c, Ui.BORDA)
            setPadding(Ui.dp(c, 12f), Ui.dp(c, 11f), Ui.dp(c, 12f), Ui.dp(c, 11f))
            Ui.tocavel(this)
            setOnClickListener { aoTocar() }
            addView(android.widget.FrameLayout(c).apply {
                background = Ui.fundo(Ui.ACENTO_SUAVE, 12f, c)
                addView(ImageView(c).apply { setImageResource(icone); imageTintList = Ui.tingir(Ui.ACENTO_CLARO) },
                    android.widget.FrameLayout.LayoutParams(Ui.dp(c, 22f), Ui.dp(c, 22f), Gravity.CENTER))
            }, LinearLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 40f)))
            val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 14f), 0, Ui.dp(c, 8f), 0) }
            textos.addView(Ui.texto(c, 16f, negrito = true).apply { text = titulo })
            if (!detalhe.isNullOrBlank()) textos.addView(Ui.texto(c, 13f, Ui.SECUNDARIO).apply { text = detalhe; setPadding(0, Ui.dp(c, 2f), 0, 0) })
            addView(textos, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageView(c).apply { setImageResource(R.drawable.ic_chevron_right); imageTintList = Ui.tingir(Ui.SECUNDARIO) },
                LinearLayout.LayoutParams(Ui.dp(c, 20f), Ui.dp(c, 20f)))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(c, 16f); marginEnd = Ui.dp(c, 16f); topMargin = Ui.dp(c, 8f)
        })
    }

    private fun separador() {
        lista.addView(View(tela), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(tela, 12f)))
    }
}
