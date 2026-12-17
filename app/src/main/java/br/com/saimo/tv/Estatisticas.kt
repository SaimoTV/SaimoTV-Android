package br.com.saimo.tv

import android.content.Context

/**
 * Estatísticas pessoais do perfil: tempo assistido, filmes e episódios vistos.
 *
 * O tempo soma a cada gravação do ponto (a cada poucos segundos), nunca mais
 * que o intervalo plausível entre duas, para uma pausa longa ou um salto não
 * inflar o total.
 */
object Estatisticas {
    private const val ARQUIVO = "estatisticas"
    private const val MAXIMO_MS = 60_000L

    private var ultimo = 0L

    private fun prefs(context: Context) = Perfis.prefs(context, ARQUIVO)

    // Tempo do aparelho todo (todos os perfis): viaja com a conta e o total é a soma de
    // todos os aparelhos, cada um com o maior valor que já mandou (o contador só cresce).
    private fun aparelho(context: Context) = context.getSharedPreferences("estatisticas_aparelho", Context.MODE_PRIVATE)

    private fun aparelhoId(context: Context): String {
        val p = aparelho(context)
        return p.getString("id", null) ?: ("a" + java.util.UUID.randomUUID().toString().replace("-", "").take(14))
            .also { p.edit().putString("id", it).apply() }
    }

    /** O que vai no pacote da conta: só este aparelho, em minutos inteiros (cada sincronia é cobrada). */
    fun pacote(context: Context): org.json.JSONObject {
        val ms = aparelho(context).getLong("ms", 0L) / 60_000L * 60_000L
        return org.json.JSONObject().apply {
            if (ms > 0) put(aparelhoId(context), org.json.JSONObject().put("ms", ms))
        }
    }

    /** O que a conta devolveu: guarda o maior de cada aparelho. */
    fun aplicar(context: Context, uso: org.json.JSONObject) {
        val p = aparelho(context)
        val meu = aparelhoId(context)
        val outros = org.json.JSONObject(p.getString("outros", "{}") ?: "{}")
        val editor = p.edit()
        for (id in uso.keys()) {
            val ms = uso.optJSONObject(id)?.optLong("ms") ?: continue
            if (id == meu) { if (ms > p.getLong("ms", 0L)) editor.putLong("ms", ms) }
            else if (ms > outros.optLong(id, 0L)) outros.put(id, ms)
        }
        editor.putString("outros", outros.toString()).apply()
    }

    private fun totalMs(context: Context): Long {
        val p = aparelho(context)
        val outros = org.json.JSONObject(p.getString("outros", "{}") ?: "{}")
        var soma = 0L
        for (id in outros.keys()) soma += outros.optLong(id, 0L)
        // Aparelho que já tinha tempo no perfil antes deste contador existir.
        return maxOf(p.getLong("ms", 0L), prefs(context).getLong("ms", 0L)) + soma
    }

    /** Chamar a cada gravação do ponto enquanto o vídeo toca. */
    fun tocando(context: Context, tocando: Boolean) {
        val agora = System.currentTimeMillis()
        val delta = agora - ultimo
        ultimo = if (tocando) agora else 0L
        if (!tocando || delta <= 0 || delta > MAXIMO_MS) return
        val p = prefs(context)
        p.edit().putLong("ms", p.getLong("ms", 0L) + delta).apply()
        val a = aparelho(context)
        a.edit().putLong("ms", a.getLong("ms", 0L) + delta).apply()
    }

    fun parar() { ultimo = 0L }

    data class Resumo(val horas: Long, val minutos: Long, val filmes: Int, val episodios: Int)

    fun resumo(context: Context): Resumo {
        val ms = totalMs(context)
        var filmes = 0
        var episodios = 0
        for ((k, v) in Perfis.prefs(context, "progresso").all) {
            if (v != true || !k.startsWith("v|")) continue
            if (k.startsWith("v|f|")) filmes++ else if (k.startsWith("v|s|")) episodios++
        }
        return Resumo(ms / 3_600_000L, ms / 60_000L % 60, filmes, episodios)
    }

    fun texto(context: Context): String {
        val r = resumo(context)
        return "${r.horas} h ${r.minutos} min · ${r.filmes} filmes · ${r.episodios} episódios"
    }
}
