package br.com.saimo.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * O que a pessoa personaliza e viaja na conta (SaimoPlayer/docs/personalizado-na-conta.md):
 * guias de programação (EPG) próprios, listas editadas no site e o ajuste dos canais regionais.
 */
object PersonalizadoNaConta {
    private fun ctx(): Context = SaimoApp.instancia!!
    private fun prefs() = ctx().getSharedPreferences("personalizado", Context.MODE_PRIVATE)
    private fun agora() = System.currentTimeMillis()

    private fun lista(chave: String): List<JSONObject> {
        val a = runCatching { JSONArray(prefs().getString(chave, "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
    private fun gravar(chave: String, itens: List<JSONObject>) =
        prefs().edit().putString(chave, JSONArray(itens).toString()).apply()

    // MARK: EPG próprio
    fun epgs(): List<Pair<String, String>> = lista("epgs").map { it.optString("url") to it.optString("nome") }
    /** Endereços de guia da pessoa; entram na frente dos do Saimo. */
    fun urlsDeEpg(): List<String> = epgs().map { it.first }

    fun adicionarEpg(url: String, nome: String): Boolean {
        val u = url.trim()
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u) || u.length > 1000) return false
        val l = lista("epgs").filter { it.optString("url") != u }
        if (l.size >= 20) return false
        gravar("epgs", l + JSONObject().put("url", u).put("nome", nome.trim().take(80)).put("em", agora()))
        return true
    }

    fun removerEpg(url: String) {
        gravar("epgs", lista("epgs").filter { it.optString("url") != url })
        gravar("epgsRem", lista("epgsRem").filter { it.optString("id") != url } + JSONObject().put("id", url).put("em", agora()))
    }

    // MARK: Listas editadas
    fun editadas(): List<JSONObject> = lista("editadas")

    fun removerEditada(id: String) {
        gravar("editadas", lista("editadas").filter { it.optString("id") != id })
        gravar("editadasRem", lista("editadasRem").filter { it.optString("id") != id } + JSONObject().put("id", id).put("em", agora()))
    }

    /** Canais das listas editadas: o `group-title` é a seção do canal. */
    fun canaisEditados(desbloqueado: Boolean): List<Channel> =
        editadas().flatMap { ler(it.optString("texto")) }
            .filter { desbloqueado || it.categoria != "Adulto" }

    fun ler(texto: String): List<Channel> {
        val saida = ArrayList<Channel>()
        val indice = HashMap<String, Int>()
        var nome = ""; var grupo = ""; var logo = ""
        fun atributo(l: String, k: String) = Regex("$k=\"([^\"]*)\"").find(l)?.groupValues?.get(1).orEmpty()
        for (bruta in texto.lineSequence()) {
            val l = bruta.trim()
            if (l.isEmpty()) continue
            if (l.startsWith("#EXTINF")) {
                nome = l.substringAfterLast(',', "").trim(); grupo = atributo(l, "group-title"); logo = atributo(l, "tvg-logo")
                continue
            }
            if (l.startsWith("#") || !Regex("^(https?://|stremio-canal:)", RegexOption.IGNORE_CASE).containsMatchIn(l)) continue
            val n = nome.ifEmpty { l.substringAfter("://").substringBefore('/') }
            val i = indice[n.lowercase()]
            if (i != null) {
                val c = saida[i]
                if (c.sources.none { it.url == l }) saida[i] = c.copy(sources = c.sources + Source(l))
            } else {
                val adulto = Categorias.de(Channel(n, null, listOf(Source(l)))) == "Adulto" ||
                    listOf("adult", "xxx", "+18", "18+", "porn", "sexy").any { grupo.lowercase().contains(it) }
                indice[n.lowercase()] = saida.size
                saida += Channel(n, logo.ifEmpty { null }, listOf(Source(l)),
                    if (adulto) "Adulto" else grupo.ifEmpty { "Minhas listas" })
            }
            nome = ""; grupo = ""; logo = ""
        }
        return saida
    }

    // MARK: Pacote da conta
    fun pacote(): JSONObject {
        val s = JSONObject()
        val em = CanaisRegionais.em(ctx())
        if (em > 0) s.put("regionais", JSONObject()
            .put("modo", CanaisRegionais.modo(ctx()).id)
            .put("escolhidos", JSONArray(CanaisRegionais.escolhidos(ctx()).sorted()))
            .put("em", em))
        val e = lista("epgs"); if (e.isNotEmpty()) s.put("epgs", JSONArray(e))
        val er = lista("epgsRem"); if (er.isNotEmpty()) s.put("epgsRemovidos", JSONArray(er.map { JSONObject().put("url", it.optString("id")).put("em", it.optLong("em")) }))
        val ed = lista("editadas"); if (ed.isNotEmpty()) s.put("editadas", JSONArray(ed))
        val edr = lista("editadasRem"); if (edr.isNotEmpty()) s.put("editadasRemovidas", JSONArray(edr))
        return s
    }

    private fun juntar(chave: String, chegou: JSONArray?, remChave: String, remChegou: JSONArray?, campoId: String, campoRem: String): Boolean {
        val rem = HashMap<String, Long>()
        lista(remChave).forEach { rem[it.optString("id")] = it.optLong("em") }
        for (i in 0 until (remChegou?.length() ?: 0)) {
            val r = remChegou!!.optJSONObject(i) ?: continue
            val id = r.optString(campoRem); if (id.isEmpty()) continue
            rem[id] = maxOf(rem[id] ?: 0L, r.optLong("em"))
        }
        gravar(remChave, rem.map { JSONObject().put("id", it.key).put("em", it.value) })
        val antes = lista(chave)
        val mapa = LinkedHashMap<String, JSONObject>()
        antes.forEach { mapa[it.optString(campoId)] = it }
        for (i in 0 until (chegou?.length() ?: 0)) {
            val o = chegou!!.optJSONObject(i) ?: continue
            val id = o.optString(campoId); if (id.isEmpty()) continue
            if ((mapa[id]?.optLong("em") ?: -1L) < o.optLong("em")) mapa[id] = o
        }
        val depois = mapa.values.filter { (rem[it.optString(campoId)] ?: -1L) < it.optLong("em") }
        val mudou = depois.map { it.toString() } != antes.map { it.toString() }
        if (mudou) gravar(chave, depois)
        return mudou
    }

    /** Junta o que veio da conta; true se algo que muda canais ou guia mudou. */
    fun aplicar(json: JSONObject): Boolean {
        var mudou = false
        json.optJSONObject("regionais")?.let { if (CanaisRegionais.aplicarDaConta(ctx(), it)) mudou = true }
        if (juntar("epgs", json.optJSONArray("epgs"), "epgsRem", json.optJSONArray("epgsRemovidos"), "url", "url")) mudou = true
        if (juntar("editadas", json.optJSONArray("editadas"), "editadasRem", json.optJSONArray("editadasRemovidas"), "id", "id")) mudou = true
        return mudou
    }
}

/** Telas simples para os guias próprios e as listas editadas (usadas na TV Box e no celular). */
object GuiasEListasTela {
    fun abrir(activity: android.app.Activity, aoMudar: () -> Unit) {
        val itens = ArrayList<Painel.Item>()
        PersonalizadoNaConta.epgs().forEach { (url, nome) ->
            itens += Painel.Item(nome.ifEmpty { "Guia próprio" }, "$url · tocar para remover", fecha = false) {
                PersonalizadoNaConta.removerEpg(url); aoMudar(); abrir(activity, aoMudar)
            }
        }
        PersonalizadoNaConta.editadas().forEach { l ->
            val id = l.optString("id")
            itens += Painel.Item(l.optString("nome").ifEmpty { "Lista editada" },
                "Editada no site · ${PersonalizadoNaConta.ler(l.optString("texto")).size} canais · tocar para remover", fecha = false) {
                PersonalizadoNaConta.removerEditada(id); aoMudar(); abrir(activity, aoMudar)
            }
        }
        itens += Painel.Item("Adicionar guia de programação (XMLTV)", "Endereço .xml do seu guia", fecha = true) {
            val campo = android.widget.EditText(activity).apply { hint = "https://…/guia.xml"; setSingleLine() }
            android.app.AlertDialog.Builder(activity)
                .setTitle("Guia de programação")
                .setView(campo)
                .setPositiveButton("Adicionar") { _, _ ->
                    val ok = PersonalizadoNaConta.adicionarEpg(campo.text.toString(), "")
                    android.widget.Toast.makeText(activity, if (ok) "Guia adicionado" else "Endereço inválido", android.widget.Toast.LENGTH_SHORT).show()
                    aoMudar(); abrir(activity, aoMudar)
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        Painel.mostrar(activity, "Guias e listas editadas", itens,
            subtitulo = "Listas editadas em saimo-tv.com.br e guias próprios; vão com a sua conta")
    }
}
