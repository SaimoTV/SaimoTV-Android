package br.com.saimo.tv.celular

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.R
import kotlin.math.abs

/**
 * O botão redondo do controle da TV, flutuando sobre as telas enquanto há uma
 * TV conectada ou lembrada (o "RemoteFab" do app antigo). Arrasta para qualquer
 * canto; tocar reconecta (se preciso) e abre o controle, que sobe como gaveta.
 */
@UnstableApi
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class BotaoControle(context: Context) : ImageView(context) {

    private var dx = 0f; private var dy = 0f; private var x0 = 0f; private var y0 = 0f; private var moveu = false

    init {
        setImageResource(R.drawable.ic_cast)
        imageTintList = Ui.tingir(Ui.FUNDO)
        val p = Ui.dp(context, 15f); setPadding(p, p, p, p)
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF6FF0DE.toInt(), Ui.ACENTO)).apply { shape = GradientDrawable.OVAL }
        elevation = Ui.dp(context, 8f).toFloat()
        contentDescription = context.getString(R.string.celular_connect_titulo)
        visibility = View.GONE
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = v.x - e.rawX; dy = v.y - e.rawY; x0 = e.rawX; y0 = e.rawY; moveu = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - x0) > 10 || abs(e.rawY - y0) > 10) moveu = true
                    if (moveu) {
                        val pai = v.parent as View
                        v.x = (e.rawX + dx).coerceIn(0f, (pai.width - v.width).toFloat())
                        v.y = (e.rawY + dy).coerceIn(0f, (pai.height - v.height).toFloat())
                    }
                }
                MotionEvent.ACTION_UP -> if (!moveu) {
                    // Desconectado: tenta a última TV de novo na hora (e a gaveta mostra a lista de TVs para conectar).
                    if (!ConnectCliente.conectado && ConnectCliente.temUltima()) ConnectCliente.reconectarUltima()
                    context.startActivity(Intent(context, RemotoActivity::class.java))
                }
            }
            true
        }
    }

    /**
     * Aparece assim que há uma TV na rede (achada pela busca), ou uma lembrada, ou conectada. Apagado enquanto não
     * conecta; tocar reconecta e abre o controle, que sobe como gaveta (lá a lista de TVs para conectar).
     */
    fun atualizar() {
        visibility = if (ConnectCliente.conectado || ConnectCliente.encontradas.isNotEmpty() || ConnectCliente.temUltima()) View.VISIBLE else View.GONE
        alpha = if (ConnectCliente.conectado) 1f else 0.7f
    }
}
