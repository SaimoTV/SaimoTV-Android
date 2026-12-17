package br.com.saimo.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sincronia do Saimo Connect: onde parou em filmes e episódios, títulos
 * favoritos e canais favoritos, entre a TV e o celular.
 *
 * Os dois lados mandam tudo ao conectar (`{"t":"dados"}`; "sync" já é o
 * pedido de estado da TV) e de novo quando algo
 * muda com o celular conectado. O formato é por título (o mesmo nos dois apps):
 *
 *   progresso:  {tipo:"f"|"s", titulo, ano, letra, temporada, episodio, pos, dur, em}
 *               pos e dur em milissegundos; em = quando foi visto (ms desde 1970)
 *   favTitulos: {tipo, titulo, ano, letra}
 *   favCanais:  nome do canal
 *   listas:     {canais, filmes, em, minhas: [{nome, link}]} — os dois endereços
 *               (em = quando foram escolhidos, ms) e as listas adicionadas por link
 *
 * Progresso: vale o mais recente. Favoritos: os dois lados ficam com a união
 * (desmarcar num aparelho não desmarca no outro). Endereços: vale o escolhido
 * por último; quem nunca escolheu (padrão ou vazio) fica com o que o outro
 * escolheu. Listas adicionadas: união pelo link (a que veio de arquivo fica
 * só no aparelho). Remoções (Remocoes.kt) viajam junto: o que foi tirado num
 * aparelho não volta pela união (só volta se entrar de novo depois).
 */
object SincroniaConnect {

    /** A letra do título no formato do Saimo: a primeira, sem acento, em maiúscula; o resto em `#`. */
    private fun letraDoTitulo(titulo: String): String {
        val c = java.text.Normalizer.normalize(titulo.trim(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").firstOrNull()?.uppercaseChar()
        return if (c != null && c in 'A'..'Z') c.toString() else "#"
    }

    private const val ARQUIVO = "progresso"

    /** Onde parou, títulos e canais favoritos de um perfil, no formato do pacote. */
    private fun dadosDoPerfil(context: Context, id: String): Triple<JSONArray, JSONArray, JSONArray> {
        val tudo = Perfis.prefs(context, ARQUIVO, id).all
        val reg = Remocoes.ler(context, id)
        val progresso = JSONArray()
        for ((chave, valor) in tudo) {
            if (!(chave.startsWith("f|") || chave.startsWith("s|")) || chave.endsWith("|d") || chave.endsWith("|t")) continue
            val pos = valor as? Long ?: continue
            if (pos <= 0) continue
            val campos = chave.split("|")
            val serie = campos[0] == "s"
            val meta = (tudo["m|$chave"] as? String)?.split("\t")
            val titulo = meta?.getOrNull(0)?.takeIf { it.isNotBlank() } ?: campos.getOrNull(1) ?: continue
            val emItem = tudo["$chave|t"] as? Long ?: 0L
            if (Remocoes.tituloRemovido(reg.prog, if (serie) "s" else "f", titulo, meta?.getOrNull(3).orEmpty(), emItem)) continue
            progresso.put(JSONObject().apply {
                put("tipo", if (serie) "s" else "f")
                put("titulo", titulo)
                put("ano", meta?.getOrNull(3).orEmpty())
                put("letra", meta?.getOrNull(2).orEmpty())
                put("temporada", campos.getOrNull(2)?.toIntOrNull() ?: 0)
                put("episodio", campos.getOrNull(3)?.toIntOrNull() ?: 0)
                put("pos", pos)
                put("dur", tudo["$chave|d"] as? Long ?: 0L)
                put("em", tudo["$chave|t"] as? Long ?: 0L)
            })
        }
        val favTitulos = JSONArray()
        for (f in lerFavTitulos(context, id)) {
            favTitulos.put(JSONObject().apply {
                put("tipo", if (f.serie) "s" else "f")
                put("titulo", f.titulo)
                put("ano", f.ano)
                put("letra", f.letra)
                reg.favEm[Remocoes.chaveTitulo(if (f.serie) "s" else "f", f.titulo, f.ano)]?.let { put("em", it) }
            })
        }
        val favCanais = JSONArray()
        for (nome in lerFavCanais(context, id)) favCanais.put(nome)
        return Triple(progresso, favTitulos, favCanais)
    }

    // Favoritos de qualquer perfil, direto do arquivo dele (o VodFavoritos e o
    // Favorites só conhecem o perfil ativo).
    private const val ARQ_FAV_TITULOS = "vodfav"
    private const val ARQ_FAV_CANAIS = "saimo"

    private fun lerFavTitulos(context: Context, id: String): List<VodFavoritos.Item> =
        Perfis.prefs(context, ARQ_FAV_TITULOS, id).getString("lista", "").orEmpty().lineSequence().mapNotNull { linha ->
            val c = linha.split("\t")
            if (c.size < 3 || c[2].isBlank()) null else VodFavoritos.Item(c[2], c[0] == "s", c[1], c.getOrNull(3).orEmpty())
        }.toList()

    private fun gravarFavTitulos(context: Context, id: String, itens: List<VodFavoritos.Item>) {
        val texto = itens.joinToString("\n") { "${if (it.serie) "s" else "f"}\t${it.letra}\t${it.titulo}\t${it.ano}" }
        Perfis.prefs(context, ARQ_FAV_TITULOS, id).edit().putString("lista", texto).commit()
    }

    private fun lerFavCanais(context: Context, id: String): Set<String> =
        Perfis.prefs(context, ARQ_FAV_CANAIS, id).getStringSet("favorites", emptySet()).orEmpty().toSet()

    fun pacote(context: Context): JSONObject {
        val (progresso, favTitulos, favCanais) = dadosDoPerfil(context, Perfis.PRINCIPAL)
        val perfis = JSONArray()
        for (p in Perfis.todos()) {
            val (pr, ft, fc) = if (p.id == Perfis.PRINCIPAL) Triple(progresso, favTitulos, favCanais) else dadosDoPerfil(context, p.id)
            perfis.put(JSONObject().put("id", p.id).put("nome", p.nome).put("avatar", p.avatar).put("em", p.em)
                .put("progresso", pr).put("favTitulos", ft).put("favCanais", fc)
                .apply {
                    if (p.codigo.isNotBlank()) put("codigo", p.codigo)
                    if (p.kids) { put("kids", true); put("idadeMax", p.idadeMax) }
                }
                .also { Remocoes.anexar(it, Remocoes.ler(context, p.id)) })
        }
        val removidos = JSONArray()
        for (r in Perfis.removidos()) removidos.put(JSONObject().put("id", r.id).put("em", r.em))
        return JSONObject().apply {
            put("t", "dados")
            // Os campos de sempre levam o perfil principal: apps sem perfis seguem funcionando.
            put("progresso", progresso)
            put("favTitulos", favTitulos)
            put("favCanais", favCanais)
            put("perfis", perfis)
            put("perfisRemovidos", removidos)
            Estatisticas.pacote(context).takeIf { it.length() > 0 }?.let { put("uso", it) }
            PersonalizadoNaConta.pacote().let { p -> p.keys().forEach { k -> put(k, p.get(k)) } }
            put("listas", JSONObject().apply {
                put("canais", Enderecos.canais.orEmpty())
                put("filmes", Enderecos.filmes.orEmpty())
                put("em", Enderecos.escolhidosEm(context))
                val regListas = Remocoes.lerListas(context)
                put("minhas", JSONArray().apply {
                    for (l in MinhasListas.todas()) {
                        val link = l.link ?: continue
                        put(JSONObject().put("nome", l.nome).put("link", link).apply { regListas.em[link]?.let { put("em", it) } })
                    }
                })
                if (regListas.rem.isNotEmpty()) put("minhasRemovidas", JSONArray(regListas.rem))
            })
        }.also { pacoteJson ->
            anexarAddonsEDebrid(
                pacote = pacoteJson,
                addons = AddonsStore.exportarJsonArray(),
                incluirDebrid = DebridStore.sincronizarConnectAtivo(),
                debridJson = if (DebridStore.sincronizarConnectAtivo()) DebridStore.exportarJson(true) else null,
            )
        }
    }

    /** Anexa `addons` e (apenas quando opt-in) `debrid` ao pacote `{t:"dados"}`. */
    fun anexarAddonsEDebrid(
        pacote: JSONObject,
        addons: JSONArray,
        incluirDebrid: Boolean,
        debridJson: JSONObject? = null,
    ): JSONObject {
        pacote.put("addons", addons)
        pacote.put("addonsRemovidos", AddonsStore.removidosJsonArray())
        if (incluirDebrid && debridJson != null) {
            pacote.put("debrid", debridJson)
        }
        return pacote
    }

    /**
     * Aplica `addons` (somente se o campo vier como JSONArray) e `debrid` (se presente),
     * preservando addons locais quando o peer remoto enviar `{t:"dados"}` legado sem `"addons"`.
     */
    fun aplicarAddonsEDebrid(json: JSONObject) {
        val addonsRemotos = if (json.has("addons")) json.optJSONArray("addons") else null
        val removidos = json.optJSONArray("addonsRemovidos")
        if (addonsRemotos != null) {
            AddonsStore.mesclarDoSync(addonsRemotos, removidos)
        } else if (removidos != null) {
            AddonsStore.mesclarDoSync(JSONArray(), removidos)
        }
        val debridObj = if (json.has("debrid")) json.optJSONObject("debrid") else null
        if (debridObj != null) {
            DebridStore.aplicarDoSync(debridObj)
        }
    }

    /** Os endereços e as listas adicionadas que vieram do celular. */
    private suspend fun aplicarListas(context: Context, l: JSONObject) {
        val em = l.optLong("em")
        val local = Enderecos.escolhidosEm(context)
        fun ler(chave: String): String? = l.optString(chave).takeIf { it.isNotBlank() }?.let { Enderecos.normalizar(it) }
        if (l.has("canais") && l.has("filmes")) {
            val canais = ler("canais")
            val filmes = ler("filmes")
            var c = Enderecos.canais
            var f = Enderecos.filmes
            if (em > local) {
                c = canais; f = filmes
            } else if (local == 0L) {
                // Aqui nunca se escolheu nada: fica o que o celular escolheu
                // (e um endereço que o celular não tem não apaga o daqui).
                if (canais != null) c = canais
                if (filmes != null) f = filmes
            }
            if (c != Enderecos.canais || f != Enderecos.filmes) {
                Enderecos.definir(context, c, f, if (em > local) em else System.currentTimeMillis())
                Listas.recarregar(context)
            }
        }
        val reg = Remocoes.juntarListas(context, l.optJSONArray("minhasRemovidas"))
        var novas = 0
        for (x in MinhasListas.todas()) {
            val link = x.link ?: continue
            if (Remocoes.listaRemovida(reg, link)) { runCatching { MinhasListas.remover(x.id, anotar = false) }; novas++ }
        }
        val minhas = l.optJSONArray("minhas") ?: JSONArray()
        for (i in 0 until minhas.length()) {
            val m = minhas.optJSONObject(i) ?: continue
            val link = m.optString("link").trim()
            if (!(link.startsWith("http://") || link.startsWith("https://"))) continue
            if (MinhasListas.todas().any { it.link == link }) continue
            if (Remocoes.listaRemovida(reg, link, m.optLong("em"))) continue
            runCatching { MinhasListas.adicionar(m.optString("nome"), link, MinhasListas.baixar(link)) }
                .onSuccess { novas++ }
        }
        if (novas > 0) runCatching { Remote.refresh(context, forcar = false) }
    }

    /** Junta o que veio do celular ao que a TV tem. */
    suspend fun aplicar(context: Context, json: JSONObject) {
        json.optJSONObject("uso")?.let { Estatisticas.aplicar(context, it) }
        if (PersonalizadoNaConta.aplicar(json)) runCatching { Epg.liberar() }
        // As fichas dizem se um título é filme ou série (ver filmeNoAcervo).
        runCatching { Generos.carregar(context) }
        val lista = json.optJSONArray("perfis")
        if (lista == null) {
            // App sem perfis do outro lado: os campos de sempre são do perfil principal.
            aplicarDoPerfil(context, Perfis.PRINCIPAL, json)
        } else {
            val remotos = mutableListOf<Pair<Perfis.Perfil, JSONObject>>()
            for (i in 0 until lista.length()) {
                val o = lista.optJSONObject(i) ?: continue
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                remotos += Perfis.Perfil(id, o.optString("nome"), o.optString("avatar"), o.optLong("em"),
                    o.optBoolean("kids"), o.optString("codigo"), Perfis.idadeValida(o.optInt("idadeMax", Perfis.IDADE_PADRAO))) to o
            }
            val remocoes = mutableListOf<Perfis.Remocao>()
            json.optJSONArray("perfisRemovidos")?.let { r ->
                for (i in 0 until r.length()) r.optJSONObject(i)?.let { remocoes += Perfis.Remocao(it.optString("id"), it.optLong("em")) }
            }
            val existem = Perfis.mesclar(remotos.map { it.first }, remocoes)
            for ((p, o) in remotos) if (p.id in existem) aplicarDoPerfil(context, p.id, o)
        }
        // O que está na memória é do perfil ativo: relê depois de juntar.
        Favorites.load(context)
        VodFavoritos.esquecer()

        json.optJSONObject("listas")?.let { runCatching { aplicarListas(context, it) } }
        runCatching { aplicarAddonsEDebrid(json) }
    }
    /**
     * Filme que chegou como série "T1 E1": o Roku até a 3.5.10 gravava o filme
     * com temporada 1 e episódio 1 e o mandava como série. O acervo decide:
     * tem ficha de filme com esse nome e nenhuma de série.
     */
    private fun filmeNoAcervo(titulo: String): Boolean = !Generos.tipoCerto(titulo, true)

    /** Junta onde parou e os favoritos de um perfil vindos do outro aparelho. */
    private fun aplicarDoPerfil(context: Context, id: String, json: JSONObject) {
        val reg = Remocoes.juntar(context, id, json)
        val prefs = Perfis.prefs(context, ARQUIVO, id)
        val editor = prefs.edit()
        // O que foi removido em outro aparelho depois de entrar aqui sai daqui também.
        if (reg.prog.isNotEmpty()) {
            val tudo = prefs.all
            for ((chave, _) in tudo) {
                if (!(chave.startsWith("f|") || chave.startsWith("s|")) || chave.endsWith("|d") || chave.endsWith("|t")) continue
                val meta = (tudo["m|$chave"] as? String)?.split("\t")
                val serie = chave.startsWith("s|")
                val nomeNaChave = chave.split("|").getOrNull(1).orEmpty()
                val titulo = meta?.getOrNull(0)?.takeIf { it.isNotBlank() } ?: if (serie) Generos.semAno(nomeNaChave) else nomeNaChave
                val ano = meta?.getOrNull(3).orEmpty()
                if (!Remocoes.tituloRemovido(reg.prog, if (serie) "s" else "f", titulo, ano, tudo["$chave|t"] as? Long ?: 0L)) continue
                editor.remove(chave).remove("$chave|d").remove("$chave|t").remove("m|$chave")
                if (serie && Remocoes.tituloRemovido(reg.prog, "s", titulo, ano, tudo["u|$nomeNaChave|t"] as? Long ?: 0L)) {
                    editor.remove("u|$nomeNaChave").remove("u|$nomeNaChave|t")
                }
            }
        }
        val lista = json.optJSONArray("progresso") ?: JSONArray()
        // Séries já guardadas aqui ("Dark (2017)"): o que chega sem ano (TVs
        // Samsung/LG) entra no mesmo nome, não num "Dark" à parte que não casa com o acervo.
        val seriesDaqui = prefs.all.keys.filter { it.startsWith("u|") && !it.endsWith("|t") }.map { it.removePrefix("u|") }
        for (i in 0 until lista.length()) {
            val p = lista.optJSONObject(i) ?: continue
            val titulo = p.optString("titulo").takeIf { it.isNotBlank() } ?: continue
            var serie = p.optString("tipo") == "s"
            val ano = p.optString("ano")
            val letra = p.optString("letra")
            var temporada = p.optInt("temporada")
            var episodio = p.optInt("episodio")
            if (serie && temporada == 1 && episodio == 1 && filmeNoAcervo(titulo)) {
                serie = false; temporada = 0; episodio = 0
            }
            val pos = p.optLong("pos")
            val em = p.optLong("em")
            if (pos <= 0 || (serie && (temporada <= 0 || episodio <= 0))) continue
            if (Remocoes.tituloRemovido(reg.prog, if (serie) "s" else "f", titulo, ano, em)) continue
            // A série é guardada com o ano no nome, como no resto do app.
            val nome = when {
                serie && ano.isNotBlank() -> "$titulo ($ano)"
                serie -> seriesDaqui.firstOrNull { it.startsWith("$titulo (") && it.endsWith(")") } ?: titulo
                else -> titulo
            }
            val chave = if (serie) Progresso.chaveEpisodio(nome, temporada, episodio) else Progresso.chaveFilme(nome)
            if (prefs.getLong("$chave|t", 0L) >= em) continue
            editor.putLong(chave, pos)
                .putLong("$chave|d", p.optLong("dur"))
                .putLong("$chave|t", em)
            // Sem a letra (TVs Samsung/LG, site antigo), a do acervo: sem ela a ficha não acha o título.
            val meta = listOf(titulo, if (serie) "s" else "f", letra.ifBlank { letraDoTitulo(titulo) }, ano, "", "0").joinToString("\t")
            if (!prefs.contains("m|$chave")) editor.putString("m|$chave", meta)
            if (serie && prefs.getLong("u|$nome|t", 0L) < em) {
                editor.putString("u|$nome", "$meta\t$temporada\t$episodio").putLong("u|$nome|t", em)
            }
        }
        // Os "T1 E1" de filme que já tinham entrado aqui viram filme de novo.
        for ((k, v) in prefs.all) {
            if (!k.startsWith("u|") || k.endsWith("|t")) continue
            val nome = k.removePrefix("u|")
            val c = (v as? String)?.split("\t") ?: continue
            if (c.getOrNull(6) != "1" || c.getOrNull(7) != "1" || !filmeNoAcervo(nome)) continue
            val ep = Progresso.chaveEpisodio(nome, 1, 1)
            val f = Progresso.chaveFilme(nome)
            val pos = prefs.getLong(ep, 0L)
            val em = prefs.getLong("$ep|t", 0L)
            if (pos > 0 && prefs.getLong("$f|t", 0L) < em) {
                editor.putLong(f, pos).putLong("$f|d", prefs.getLong("$ep|d", 0L)).putLong("$f|t", em)
                    .putString("m|$f", listOf(nome, "f", c.getOrNull(2).orEmpty().ifBlank { letraDoTitulo(nome) }, "", "", "0").joinToString("\t"))
            }
            editor.remove(k).remove("$k|t").remove(ep).remove("$ep|d").remove("$ep|t").remove("m|$ep")
        }
        editor.apply()

        val titulos = json.optJSONArray("favTitulos") ?: JSONArray()
        val atuais = lerFavTitulos(context, id).toMutableList()
        var mudou = atuais.removeAll {
            val t = if (it.serie) "s" else "f"
            Remocoes.tituloRemovido(reg.fav, t, it.titulo, it.ano, reg.favEm[Remocoes.chaveTitulo(t, it.titulo, it.ano)] ?: 0L)
        }
        for (i in 0 until titulos.length()) {
            val f = titulos.optJSONObject(i) ?: continue
            val titulo = f.optString("titulo").takeIf { it.isNotBlank() } ?: continue
            val tipoQueVeio = f.optString("tipo") == "s"
            // O tipo que vale é o do acervo (favorito de série chegava como filme e não abria).
            val serie = Generos.tipoCerto(titulo, tipoQueVeio)
            val ano = f.optString("ano")
            if (Remocoes.tituloRemovido(reg.fav, if (serie) "s" else "f", titulo, ano, f.optLong("em"))) continue
            if (atuais.none { it.titulo == titulo && it.serie == serie && (it.ano == ano || ano.isBlank() || it.ano.isBlank()) }) {
                atuais.add(0, VodFavoritos.Item(titulo, serie, f.optString("letra").ifBlank { letraDoTitulo(titulo) }, ano))
                mudou = true
            }
        }
        if (mudou) gravarFavTitulos(context, id, atuais)

        val canais = json.optJSONArray("favCanais") ?: JSONArray()
        val favs = lerFavCanais(context, id).toMutableSet()
        val tirou = favs.removeAll { Remocoes.canalRemovido(reg, it) }
        val antes = favs.size
        for (i in 0 until canais.length()) canais.optString(i).takeIf { it.isNotBlank() && !Remocoes.canalRemovido(reg, it) }?.let { favs += it }
        if (tirou || favs.size != antes) Perfis.prefs(context, ARQ_FAV_CANAIS, id).edit().putStringSet("favorites", HashSet(favs)).commit()
    }

}
