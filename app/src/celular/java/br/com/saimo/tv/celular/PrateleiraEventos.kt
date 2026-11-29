package br.com.saimo.tv.celular

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.saimo.tv.AgendaDeJogos
import br.com.saimo.tv.AgendaDeJogos.Jogo
import br.com.saimo.tv.R
import br.com.saimo.tv.semDerrubar
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.launch

/**
 * Os jogos que estão passando agora, no topo da aba TV: escudos, placar e o
 * canal; um toque assiste (ou pergunta se é na TV conectada). Some quando não
 * há jogo ao vivo em canal da lista. "Ver todos" abre os Eventos.
 */
@UnstableApi
internal class PrateleiraEventos(private val tela: AppCompatActivity) {

    private var jogos: List<Jogo> = emptyList()
    private val adaptador = Cartoes()
    val vista: View by lazy { montar() }

    /** Busca de novo (a agenda do monitor, que custa, só roda a cada poucos minutos dentro do AgendaDeJogos). */
    fun atualizar() {
        tela.lifecycleScope.launch(semDerrubar) {
            if (!br.com.saimo.tv.OnDemandFiltro.eventosVisiveis(tela)) { jogos = emptyList(); adaptador.notifyDataSetChanged(); vista.visibility = View.GONE; return@launch }
            val agora = System.currentTimeMillis()
            val novos = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { AgendaDeJogos.buscar(false) }.getOrNull().orEmpty() }
                .filter { it.canal != null && it.aoVivo(agora) && !it.acabou(agora) }.sortedBy { it.inicio }.take(12)
            jogos = novos
            adaptador.notifyDataSetChanged()
            vista.visibility = if (novos.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun montar(): View {
        val c = tela
        val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        raiz.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 20f), Ui.dp(c, 2f), Ui.dp(c, 12f), Ui.dp(c, 4f))
            addView(View(c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.AO_VIVO) } },
                LinearLayout.LayoutParams(Ui.dp(c, 8f), Ui.dp(c, 8f)).apply { marginEnd = Ui.dp(c, 8f) })
            addView(Ui.texto(c, 15f, negrito = true).apply { text = c.getString(R.string.celular_jogos_agora) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.texto(c, 13f, Ui.ACENTO_CLARO, negrito = true).apply {
                text = c.getString(R.string.celular_ver_tudo); setPadding(Ui.dp(c, 8f), Ui.dp(c, 4f), Ui.dp(c, 8f), Ui.dp(c, 4f))
                Ui.tocavel(this); setOnClickListener { c.startActivity(android.content.Intent(c, CelularEventosActivity::class.java)) }
            })
        })
        raiz.addView(RecyclerView(c).apply {
            layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false).apply { isMeasurementCacheEnabled = false }
            adapter = adaptador
            clipToPadding = false
            setPadding(Ui.dp(c, 12f), 0, Ui.dp(c, 12f), Ui.dp(c, 4f))
        })
        return raiz
    }

    private inner class Cartoes : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = jogos.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val c = parent.context
            return object : RecyclerView.ViewHolder(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.fundo(Ui.CARTAO, 16f, c, 0x66FF4D4F)
                setPadding(Ui.dp(c, 12f), Ui.dp(c, 10f), Ui.dp(c, 12f), Ui.dp(c, 10f))
                layoutParams = RecyclerView.LayoutParams(Ui.dp(c, 250f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = Ui.dp(c, 4f); marginEnd = Ui.dp(c, 4f) }
                Ui.tocavel(this)
            }) {}
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            val j = jogos[position]
            val v = h.itemView as LinearLayout
            val c = v.context
            v.removeAllViews()
            v.setOnClickListener { abrirJogoDaAgenda(tela, j) }
            // Campeonato e o tempo de jogo.
            v.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(Ui.texto(c, 11f, Ui.SECUNDARIO, negrito = true).apply { text = j.liga; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Ui.texto(c, 10f, 0xFFF87171.toInt(), negrito = true).apply { text = listOf(c.getString(R.string.celular_connect_ao_vivo), j.tempo).filter { it.isNotBlank() }.joinToString(" ") })
            })
            // Escudos e placar.
            v.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, Ui.dp(c, 8f), 0, Ui.dp(c, 8f))
                fun escudo(url: String, nome: String) = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    addView(ImageView(c).apply { scaleType = ImageView.ScaleType.FIT_CENTER; if (url.isNotBlank()) load(url) { crossfade(true) } }, LinearLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 40f)))
                    addView(Ui.texto(c, 11f).apply { text = nome; gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, Ui.dp(c, 2f), 0, 0) })
                }
                addView(escudo(j.casaLogo, j.casa), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Ui.texto(c, if (j.placar.isNotBlank()) 20f else 14f, 0xFFF87171.toInt(), negrito = true).apply { text = j.placar.ifBlank { "X" } })
                addView(escudo(j.foraLogo, j.fora), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            // O canal.
            v.addView(Ui.texto(c, 12f, Ui.ACENTO_CLARO, negrito = true).apply {
                text = "▶  " + (j.canal?.name ?: ""); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
            })
        }
    }
}
