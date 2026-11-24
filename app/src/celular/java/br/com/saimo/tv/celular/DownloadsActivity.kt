package br.com.saimo.tv.celular

import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.PlayerActivity
import br.com.saimo.tv.R
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * O que foi baixado: tocar sem internet, ver o andamento do que ainda baixa e
 * apagar. Um toque longo (ou o lixo) apaga.
 */
@UnstableApi
class DownloadsActivity : AppCompatActivity() {

    private lateinit var lista: LinearLayout
    private lateinit var vazio: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(montarTela())
        // O andamento dos que ainda baixam, a cada segundo e meio.
        lifecycleScope.launch(semDerrubar) {
            while (true) { montar(); delay(1500) }
        }
    }

    private fun montar() {
        val itens = Baixados.todos(this).sortedByDescending { it.em }
        vazio.visibility = if (itens.isEmpty()) View.VISIBLE else View.GONE
        lista.removeAllViews()
        itens.forEach { lista.addView(linha(it)) }
    }

    private fun linha(item: Baixados.Item): View {
        val c = this
        val estado = Baixados.estado(c, item)
        val pronto = Baixados.arquivoPronto(c, item)
        val linha = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 16f), Ui.dp(c, 10f), Ui.dp(c, 8f), Ui.dp(c, 10f))
            Ui.tocavel(this)
            setOnClickListener {
                if (pronto != null) PlayerActivity.abrir(c, item.alvo, item.temporada, item.episodio, directUrl = pronto)
            }
            setOnLongClickListener { apagar(item); true }
        }
        val quadro = FrameLayout(c).apply { background = Ui.fundo(Ui.CARTAO, 8f, c); clipToOutline = true }
        quadro.addView(Ui.texto(c, 18f, Ui.SECUNDARIO, negrito = true).apply { text = item.alvo.titulo.take(1).uppercase(); gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (item.capa.isNotBlank()) quadro.addView(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; load(item.capa) { crossfade(true) } },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        linha.addView(quadro, LinearLayout.LayoutParams(Ui.dp(c, 56f), Ui.dp(c, 84f)))
        val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 14f), 0, Ui.dp(c, 8f), 0) }
        textos.addView(Ui.texto(c, 15f, negrito = true).apply { text = item.rotulo; maxLines = 2 })
        val situacao = when {
            pronto != null -> getString(R.string.celular_baixado, tamanho(File(item.arquivo).length()))
            estado == null -> getString(R.string.celular_download_sumiu)
            estado.falhou -> getString(R.string.celular_download_falhou)
            estado.total > 0 -> getString(R.string.celular_baixando, (estado.fracao * 100).toInt(), tamanho(estado.total))
            else -> getString(R.string.celular_na_fila)
        }
        textos.addView(Ui.texto(c, 13f, if (pronto != null) Ui.ACENTO else Ui.SECUNDARIO).apply { text = situacao })
        if (pronto == null && estado != null && !estado.falhou) textos.addView(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = (estado.fracao * 1000).toInt()
            isIndeterminate = estado.total <= 0
            progressTintList = Ui.tingir(Ui.ACENTO); progressBackgroundTintList = Ui.tingir(Ui.CARTAO_FORTE)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 6f)).apply { topMargin = Ui.dp(c, 6f) })
        linha.addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        linha.addView(ImageView(c).apply {
            setImageResource(R.drawable.ic_delete); imageTintList = Ui.tingir(Ui.SECUNDARIO)
            contentDescription = getString(R.string.celular_apagar)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p)
            Ui.tocavel(this); setOnClickListener { apagar(item) }
        }, LinearLayout.LayoutParams(Ui.dp(c, 44f), Ui.dp(c, 44f)))
        return linha
    }

    private fun apagar(item: Baixados.Item) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.celular_apagar_titulo)
            .setMessage(getString(R.string.celular_apagar_texto, item.rotulo))
            .setPositiveButton(R.string.celular_apagar) { _, _ -> Baixados.remover(this, item); montar() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun tamanho(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        else -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    }

    private fun montarTela(): View {
        val c = this
        val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FUNDO) }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()); v.setPadding(0, b.top, 0, b.bottom); insets
        }
        val topo = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(c, 8f), Ui.dp(c, 10f), Ui.dp(c, 16f), Ui.dp(c, 6f)) }
        topo.addView(ImageView(c).apply {
            setImageResource(R.drawable.ic_arrow_back); imageTintList = Ui.tingir(Ui.TEXTO)
            val p = Ui.dp(c, 10f); setPadding(p, p, p, p); contentDescription = getString(R.string.celular_voltar)
            Ui.tocavel(this); setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(Ui.dp(c, 48f), Ui.dp(c, 48f)))
        topo.addView(Ui.texto(c, 24f, negrito = true).apply { text = getString(R.string.celular_downloads); setPadding(Ui.dp(c, 6f), 0, 0, 0) })
        raiz.addView(topo)
        val miolo = FrameLayout(c)
        lista = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        miolo.addView(ScrollView(c).apply { addView(lista) })
        vazio = Ui.texto(c, 15f, Ui.SECUNDARIO).apply {
            text = getString(R.string.celular_downloads_vazio); gravity = Gravity.CENTER
            setPadding(Ui.dp(c, 32f), 0, Ui.dp(c, 32f), 0)
        }
        miolo.addView(vazio, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        raiz.addView(miolo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return raiz
    }
}
