package br.com.saimo.tv.celular

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.Channel
import br.com.saimo.tv.Conta
import br.com.saimo.tv.SincroniaConnect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/**
 * Traz o que estava no app de celular antigo (React Native) quando o nativo é
 * instalado por cima dele: o id é o mesmo, então os dados antigos continuam na
 * pasta do app (AsyncStorage, banco `RKStorage`).
 *
 * Os dados viram um pacote do Saimo Connect (`{t:"dados"}`), o mesmo que o
 * app antigo mandava para a TV, e entram pelo [SincroniaConnect.aplicar] do TV
 * Box, que já sabe juntar perfis, onde parou, favoritos, listas, addons e Debrid.
 *
 * Duas fases: a primeira (endereços, Minhas listas, addons, Debrid e a sessão
 * da Conta Saimo) logo ao abrir; a segunda (perfis, onde parou, favoritos)
 * depois que os canais chegam, porque o app antigo guardava os canais
 * favoritos pelo id, e o nome só se descobre com a lista de canais em mãos.
 */
@UnstableApi
internal object MigracaoDoAppAntigo {

    private const val PREFS = "celular_migracao"
    private const val BANCO = "RKStorage"
    private const val PRINCIPAL = "principal"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ler(c: Context): Map<String, String>? {
        val arquivo = c.getDatabasePath(BANCO)
        if (!arquivo.exists()) return null
        return runCatching {
            SQLiteDatabase.openDatabase(arquivo.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT key, value FROM catalystLocalStorage", null).use { cur ->
                    buildMap { while (cur.moveToNext()) put(cur.getString(0), cur.getString(1) ?: "") }
                }
            }
        }.onFailure { Log.w("SaimoTV", "migração: não li o banco do app antigo", it) }.getOrNull()
    }

    private fun json(texto: String?): JSONObject? = texto?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** O estado de um store zustand persistido (`{state: {...}, version}`). */
    private fun estado(dados: Map<String, String>, chave: String): JSONObject? = json(dados[chave])?.optJSONObject("state")

    private fun chaveDoPerfil(chave: String, id: String) = if (id == PRINCIPAL) chave else "$chave@$id"

    /** Fase 1: listas, addons, Debrid e a conta. */
    suspend fun primeiraFase(c: Context) = withContext(Dispatchers.IO) {
        if (prefs(c).getBoolean("fase1", false)) return@withContext
        val dados = ler(c)
        if (dados == null) { prefs(c).edit().putBoolean("fase1", true).putBoolean("fase2", true).apply(); return@withContext }
        val pacote = JSONObject().put("t", "dados")

        estado(dados, "saimo-links")?.let { l ->
            val minhas = JSONArray()
            runCatching { JSONArray(dados["minhas_listas_v1"] ?: "[]") }.getOrNull()?.let { arr ->
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val link = m.optString("link")
                    if (link.startsWith("http")) minhas.put(JSONObject().put("nome", m.optString("nome")).put("link", link))
                }
            }
            pacote.put("listas", JSONObject()
                .put("canais", l.optString("linkCanais"))
                .put("filmes", l.optString("linkFilmes"))
                .put("em", l.optLong("linksEm").takeIf { it > 0 } ?: System.currentTimeMillis())
                .put("minhas", minhas))
        }
        runCatching { JSONArray(dados["saimo_addons_v1"] ?: "") }.getOrNull()?.let { arr ->
            val addons = JSONArray()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val url = a.optString("transportUrl").ifBlank { a.optString("url") }
                if (url.isBlank()) continue
                addons.put(JSONObject().put("url", url).put("transportUrl", url).put("enabled", a.optBoolean("enabled", true))
                    .put("order", i).put("id", a.optString("id")).put("name", a.optString("name")))
            }
            if (addons.length() > 0) pacote.put("addons", addons)
        }
        json(dados["saimo_debrid_v1"])?.let { pacote.put("debrid", it) }

        runCatching { SincroniaConnect.aplicar(c, pacote) }
            .onFailure { Log.w("SaimoTV", "migração: fase 1", it) }
        json(dados["saimo-conta-v1"])?.let { conta ->
            val token = conta.optString("token")
            if (token.isNotBlank() && token != "null") Conta.adotarSessao(token, conta.optString("email").takeIf { it.isNotBlank() && it != "null" })
        }
        prefs(c).edit().putBoolean("fase1", true).apply()
        Log.i("SaimoTV", "migração do app antigo: fase 1 feita")
    }

    /** Fase 2: perfis, onde parou e favoritos (com os canais já carregados). */
    suspend fun segundaFase(c: Context, canais: List<Channel>) = withContext(Dispatchers.IO) {
        if (prefs(c).getBoolean("fase2", false)) return@withContext
        val dados = ler(c) ?: run { prefs(c).edit().putBoolean("fase2", true).apply(); return@withContext }
        val porId = canais.associateBy { "remote-" + slug(it.name) }

        val estadoPerfis = json(dados["saimo-perfis"])
        val lista = estadoPerfis?.optJSONArray("lista")
        val ids = buildList {
            add(PRINCIPAL)
            if (lista != null) for (i in 0 until lista.length()) lista.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() && it != PRINCIPAL }?.let { add(it) }
        }
        val perfis = JSONArray()
        for (id in ids) {
            val meta = (0 until (lista?.length() ?: 0)).mapNotNull { lista?.optJSONObject(it) }.firstOrNull { it.optString("id") == id }
            val media = estado(dados, chaveDoPerfil("saimo-media-store", id))
            val favCanais = estado(dados, chaveDoPerfil("saimo-favorites", id))?.optJSONArray("favorites")
            perfis.put(JSONObject().apply {
                put("id", id)
                put("nome", meta?.optString("nome")?.takeIf { it.isNotBlank() } ?: "Principal")
                put("avatar", meta?.optString("avatar")?.takeIf { it.isNotBlank() } ?: "gato")
                put("em", meta?.optLong("em") ?: 0L)
                if (meta?.optBoolean("kids") == true) { put("kids", true); put("codigo", meta.optString("codigo")) }
                put("progresso", progresso(media))
                put("favTitulos", favTitulos(media))
                put("favCanais", JSONArray().apply {
                    if (favCanais != null) for (i in 0 until favCanais.length()) porId[favCanais.optString(i)]?.let { put(it.name) }
                })
            })
        }
        val pacote = JSONObject().put("t", "dados").put("perfis", perfis)
        runCatching { SincroniaConnect.aplicar(c, pacote) }
            .onFailure { Log.w("SaimoTV", "migração: fase 2", it) }
        prefs(c).edit().putBoolean("fase2", true).apply()
        Log.i("SaimoTV", "migração do app antigo: fase 2 feita (${ids.size} perfis)")
    }

    /** `saimo|m|<letra>|<título>|<ano>` (e `...|e|<temporada>|<episódio>` nos episódios). */
    private data class IdVod(val serie: Boolean, val letra: String, val titulo: String, val ano: String, val temporada: Int, val episodio: Int)

    private fun lerId(id: String): IdVod? {
        val ep = Regex("^(.*)\\|e\\|(\\d+)\\|(\\d+)$").find(id)
        val base = ep?.groupValues?.get(1) ?: id
        val c = base.split("|")
        if (c.size != 5 || c[0] != "saimo" || c[1] !in setOf("m", "s")) return null
        fun dec(s: String) = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
        return IdVod(c[1] == "s", dec(c[2]), dec(c[3]), dec(c[4]),
            ep?.groupValues?.get(2)?.toIntOrNull() ?: 0, ep?.groupValues?.get(3)?.toIntOrNull() ?: 0)
    }

    private fun progresso(media: JSONObject?): JSONArray {
        val saida = JSONArray()
        val historico = media?.optJSONArray("watchHistory") ?: return saida
        for (i in 0 until historico.length()) {
            val h = historico.optJSONObject(i) ?: continue
            val pos = h.optDouble("progress", 0.0)
            if (pos <= 0) continue
            val v = lerId(h.optString("id")) ?: continue
            if (v.serie && (v.temporada <= 0 || v.episodio <= 0)) continue
            saida.put(JSONObject()
                .put("tipo", if (v.serie) "s" else "f").put("titulo", v.titulo).put("ano", v.ano).put("letra", v.letra)
                .put("temporada", v.temporada).put("episodio", v.episodio)
                .put("pos", (pos * 1000).toLong()).put("dur", (h.optDouble("duration", 0.0) * 1000).toLong())
                .put("em", h.optLong("watchedAt")))
        }
        return saida
    }

    private fun favTitulos(media: JSONObject?): JSONArray {
        val saida = JSONArray()
        val favs = media?.optJSONArray("favorites") ?: return saida
        for (i in 0 until favs.length()) {
            val f = favs.optJSONObject(i) ?: continue
            val v = lerId(f.optString("id")) ?: continue
            saida.put(JSONObject().put("tipo", if (v.serie) "s" else "f").put("titulo", v.titulo).put("ano", v.ano)
                .put("letra", v.letra).apply { f.optLong("addedAt").takeIf { it > 0 }?.let { put("em", it) } })
        }
        return saida
    }

    /** O id de canal do app antigo: o nome sem acento, minúsculo, com hífens. */
    private fun slug(nome: String): String =
        Normalizer.normalize(nome, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')
}
