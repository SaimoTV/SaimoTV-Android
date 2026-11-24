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
import br.com.saimo.tv.EventosActivity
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
        val perfil = Perfis.ativo()
        item(R.drawable.ic_edit_perfil, c.getString(R.string.celular_perfil, perfil.nome), c.getString(R.string.celular_perfil_trocar)) {
            PerfisActivity.abrir(c)
        }
        item(R.drawable.ic_cast, c.getString(R.string.celular_conta),
            if (Conta.logado) c.getString(R.string.celular_conta_logada) else c.getString(R.string.celular_conta_entrar)) {
            ContaTela.abrir(c) { montarItens() }
        }
        item(R.drawable.ic_cast, c.getString(R.string.celular_connect_mais), c.getString(R.string.celular_connect_mais_dica)) {
            c.startActivity(Intent(c, RemotoActivity::class.java))
        }
        separador()
        item(R.drawable.ic_search, c.getString(R.string.celular_buscar), null) { BuscaActivity.abrir(c) }
        item(R.drawable.ic_arrow_down, c.getString(R.string.celular_downloads), c.getString(R.string.celular_downloads_dica)) {
            c.startActivity(Intent(c, DownloadsActivity::class.java))
        }
        item(R.drawable.ic_guide, c.getString(R.string.guide), null) { c.startActivity(Intent(c, GuideActivity::class.java)) }
        item(R.drawable.ic_football, c.getString(R.string.celular_eventos), null) { c.startActivity(Intent(c, EventosActivity::class.java)) }
        item(R.drawable.ic_radio, c.getString(R.string.celular_radios), null) { c.startActivity(Intent(c, RadiosActivity::class.java)) }
        item(R.drawable.ic_theater_comedy, c.getString(R.string.celular_novelinhas), null) { NovelinhasActivity.abrir(c) }
        separador()
        item(R.drawable.ic_list, c.getString(R.string.celular_minhas_listas), null) {
            MinhasListasTela.mostrar(c, escolherArquivo) { montarItens() }
        }
        item(R.drawable.ic_grid, c.getString(R.string.celular_addons), null) { AddonsTela.abrir(c) }
        item(R.drawable.ic_auto_awesome, c.getString(R.string.celular_acessibilidade), null) { AcessibilidadeActivity.abrir(c) }
        item(R.drawable.ic_settings, c.getString(R.string.celular_ajustes), null) { c.startActivity(Intent(c, AjustesActivity::class.java)) }
        item(R.drawable.ic_favorite, c.getString(R.string.celular_apoie), null) { c.startActivity(Intent(c, DoacaoActivity::class.java)) }
    }

    private fun item(icone: Int, titulo: String, detalhe: String?, aoTocar: () -> Unit) {
        val c = tela
        lista.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 20f), Ui.dp(c, 14f), Ui.dp(c, 20f), Ui.dp(c, 14f))
            Ui.tocavel(this)
            setOnClickListener { aoTocar() }
            addView(ImageView(c).apply { setImageResource(icone); imageTintList = Ui.tingir(Ui.ACENTO) },
                LinearLayout.LayoutParams(Ui.dp(c, 26f), Ui.dp(c, 26f)))
            val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 18f), 0, 0, 0) }
            textos.addView(Ui.texto(c, 16f).apply { text = titulo })
            if (!detalhe.isNullOrBlank()) textos.addView(Ui.texto(c, 13f, Ui.SECUNDARIO).apply { text = detalhe })
            addView(textos)
        })
    }

    private fun separador() {
        lista.addView(View(tela).apply { setBackgroundColor(Ui.CARTAO) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(tela, 1f)).apply {
                topMargin = Ui.dp(tela, 6f); bottomMargin = Ui.dp(tela, 6f)
            })
    }
}
