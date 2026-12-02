package br.com.saimo.tv.celular

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import br.com.saimo.tv.AgendaDeJogos
import br.com.saimo.tv.Alvo
import br.com.saimo.tv.Categorias
import br.com.saimo.tv.CategoriasVod
import br.com.saimo.tv.Channel
import br.com.saimo.tv.Epg
import br.com.saimo.tv.Favorites
import br.com.saimo.tv.FontesDesativadas
import br.com.saimo.tv.Generos
import br.com.saimo.tv.MinhasListas
import br.com.saimo.tv.Novelinhas
import br.com.saimo.tv.OnDemandFiltro
import br.com.saimo.tv.OnDemandFiltro.Cat
import br.com.saimo.tv.Playback
import br.com.saimo.tv.Preferencias
import br.com.saimo.tv.Progresso
import br.com.saimo.tv.R
import br.com.saimo.tv.Radios
import br.com.saimo.tv.Source
import br.com.saimo.tv.Titulos
import br.com.saimo.tv.Vod
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Tudo do Saimo para o carro (Android Auto), só em áudio: o carro andando não
 * mostra vídeo. Quatro abas na raiz — Continuar, Ao vivo, On Demand e Rádios —,
 * e dentro delas canais (por categoria, favoritos, jogos de agora), filmes,
 * séries (temporadas e episódios), animes, doramas, novelas, novelinhas, kids
 * e rádios. Respeita o "O que mostrar no On Demand" dos Ajustes. A busca (por
 * voz também) acha canais, rádios, filmes, séries e novelinhas.
 */
@UnstableApi
internal class CatalogoCarro(private val ctx: Context) {

    companion object {
        const val RAIZ = "raiz"
        const val CONTINUAR = "continuar"
        const val AO_VIVO = "aovivo"
        const val ON_DEMAND = "ondemand"
        const val RADIOS = "radios"
        private const val FAVORITOS = "ao:fav"
        private const val EVENTOS = "ao:eventos"
        private const val CATEGORIA = "ao:cat:"
        private const val ESTILO = "estilo:"
        private const val TODAS = "todas"
        private const val CAT = "od:"
        private const val ALTA = "alta:"
        private const val LETRA = "letra:"
        private const val SERIE = "ser|"
        private const val TEMPORADA = "tmp|"
        private const val NOVELINHA = "nov:"
        private const val CANAL = "canal:"
        private const val RADIO = "radio:"
        private const val VOD = "vod|"
        private const val NOVEP = "novep:"
        private const val LIMITE = 1000
    }

    /** As fontes de cada item que já foi resolvido para tocar (canal pode ter mais de uma, para tentar a seguinte). */
    val fontes = ConcurrentHashMap<String, List<Source>>()

    /** Onde retomar um título que estava em andamento. */
    val inicios = ConcurrentHashMap<String, Long>()

    /**
     * Em que pasta o carro viu cada canal e rádio: tocar um deles monta a fila
     * com a pasta inteira, e o avançar/voltar do volante troca de canal.
     */
    private val pastaDe = ConcurrentHashMap<String, String>()

    // ---------- peças ----------

    private fun pasta(id: String, titulo: String, subtitulo: String? = null, capa: String? = null) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(titulo).setSubtitle(subtitulo).setArtworkUri(capa?.let { Uri.parse(it) })
            .setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()

    private fun tocavel(id: String, titulo: String, artista: String?, capa: String? = null, tipo: Int = MediaMetadata.MEDIA_TYPE_VIDEO, uri: String? = null) =
        MediaItem.Builder().setMediaId(id).apply { uri?.let { setUri(it) } }
            .setMediaMetadata(MediaMetadata.Builder().setTitle(titulo).setArtist(artista).setArtworkUri(capa?.let { Uri.parse(it) })
                .setIsBrowsable(false).setIsPlayable(true).setMediaType(tipo).build()).build()

    private fun cod(vararg partes: String) = partes.joinToString(",") { Uri.encode(it) }
    private fun dec(texto: String) = texto.split(",").map { Uri.decode(it) }

    private fun alvoCod(a: Alvo) = cod(a.titulo, if (a.serie) "1" else "0", a.letra, a.ano, a.colecao, a.tmdbId.toString())
    private fun alvoDe(texto: String): Alvo {
        val p = dec(texto)
        return Alvo(p[0], p.getOrNull(1) == "1", p.getOrNull(2).orEmpty(), p.getOrNull(3).orEmpty(), p.getOrNull(4).orEmpty(), p.getOrNull(5)?.toIntOrNull() ?: 0)
    }

    private fun letraDe(t: String): String {
        val c = Generos.semAno(t).trim().firstOrNull { it.isLetterOrDigit() } ?: return "#"
        val d = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).first().uppercaseChar()
        return if (d in 'A'..'Z') d.toString() else "#"
    }

    private fun norm(t: String) = Radios.chave(t)

    // ---------- os dados ----------

    private fun canais(): List<Channel> = FontesDesativadas.peneirarCanais(Categorias.ordenar(MinhasListas.canaisDaTela()))

    private data class Titulo(val alvo: Alvo, val capa: String? = null)

    private var cacheTitulos: Pair<String, List<Titulo>>? = null

    private suspend fun titulosDe(cat: Cat): List<Titulo> {
        val chave = "${cat.chave}@${OnDemandFiltro.versao.get()}"
        cacheTitulos?.let { if (it.first == chave) return it.second }
        CategoriasVod.carregar(ctx)
        val lista: List<Titulo> = when (cat) {
            Cat.ANIMES, Cat.DORAMAS -> {
                val tipo = if (cat == Cat.ANIMES) "animes" else "doramas"
                Vod.colecao(ctx, tipo).map { Titulo(Alvo(it.titulo, true, "", it.ano, tipo, it.tmdbId.toIntOrNull() ?: 0)) }
            }
            Cat.NOVELINHAS -> Novelinhas.carregar(ctx).map { Titulo(Alvo(it.titulo, true, "novelinha", "", "novelinha:" + it.id), it.capa) }
            else -> Vod.entradas(ctx).filter { OnDemandFiltro.categoriaDe(it.achado.titulo, it.achado.serie) == cat }
                .map { Titulo(Alvo(it.achado.titulo, it.achado.serie, it.achado.letra, it.achado.ano)) }
        }
        // Ordem pelo primeiro caractere de verdade ("#Alive" fica no A, não antes de tudo).
        val ordenada = lista.sortedBy { norm(Generos.semAno(it.alvo.titulo)).dropWhile { c -> !c.isLetterOrDigit() } }
        cacheTitulos = chave to ordenada
        return ordenada
    }

    private fun itemDoTitulo(t: Titulo): MediaItem {
        val a = t.alvo
        val capa = t.capa ?: Generos.capa(a.titulo, a.serie)
        if (a.colecao.startsWith("novelinha:")) return pasta(NOVELINHA + a.colecao.removePrefix("novelinha:"), a.titulo, null, capa)
        return if (a.serie) pasta(SERIE + alvoCod(a), Generos.semAno(a.titulo), ctx.getString(R.string.vod_series), capa)
        else tocavel(VOD + alvoCod(a) + "|0|0", Generos.semAno(a.titulo), a.ano.ifBlank { ctx.getString(R.string.vod_filmes) }, capa)
    }

    // ---------- navegação ----------

    suspend fun filhos(pai: String): List<MediaItem> {
        val itens = montarFilhos(pai)
        for (it in itens) if (it.mediaMetadata.isPlayable == true && (it.mediaId.startsWith(CANAL) || it.mediaId.startsWith(RADIO))) pastaDe[it.mediaId] = pai
        return itens
    }

    /**
     * A fila de quem tocou um canal ou rádio pelo carro: os da mesma pasta, já
     * prontos, e a posição do escolhido. Nula fora disso (filme, episódio, voz).
     */
    suspend fun fila(id: String): Pair<List<MediaItem>, Int>? {
        val pai = pastaDe[id] ?: return null
        val lista = filhos(pai).filter { it.mediaMetadata.isPlayable == true && (it.mediaId.startsWith(CANAL) || it.mediaId.startsWith(RADIO)) }
            .mapNotNull { resolver(it) }
        val i = lista.indexOfFirst { it.mediaId == id }
        return if (i < 0 || lista.size < 2) null else lista to i
    }

    private suspend fun montarFilhos(pai: String): List<MediaItem> {
        val radios = Radios.locais(ctx)
        return when {
            pai == RAIZ -> buildList {
                // Só aparece quando há o que continuar (pasta vazia no carro não ajuda).
                if (continuar().isNotEmpty()) add(pasta(CONTINUAR, ctx.getString(R.string.celular_carro_continuar)))
                add(pasta(AO_VIVO, ctx.getString(R.string.celular_aba_tv)))
                add(pasta(ON_DEMAND, ctx.getString(R.string.menu_on_demand)))
                add(pasta(RADIOS, ctx.getString(R.string.celular_radios)))
            }
            pai == CONTINUAR -> continuar()
            pai == AO_VIVO -> buildList {
                if (canais().any { Favorites.contains(it.name) }) add(pasta(FAVORITOS, ctx.getString(R.string.celular_canais_favoritos)))
                if (OnDemandFiltro.eventosVisiveis(ctx)) add(pasta(EVENTOS, ctx.getString(R.string.celular_eventos)))
                canais().map { Categorias.de(it) }.distinct().forEach { add(pasta(CATEGORIA + Uri.encode(it), it)) }
            }
            pai == FAVORITOS -> canais().filter { Favorites.contains(it.name) }.mapNotNull(::itemDoCanal)
            pai == EVENTOS -> eventos()
            pai.startsWith(CATEGORIA) -> { val c = Uri.decode(pai.removePrefix(CATEGORIA)); canais().filter { Categorias.de(it) == c }.mapNotNull(::itemDoCanal) }
            pai == ON_DEMAND -> Cat.values().filter { OnDemandFiltro.visivel(ctx, it) }.mapNotNull { cat ->
                if (cat == Cat.NOVELINHAS && Novelinhas.carregar(ctx).isEmpty()) null
                else pasta(CAT + cat.chave, ctx.getString(cat.rotulo))
            }
            pai.startsWith(CAT) -> {
                val cat = Cat.values().first { it.chave == pai.removePrefix(CAT) }
                val titulos = titulosDe(cat)
                if (cat == Cat.NOVELINHAS) titulos.take(LIMITE).map(::itemDoTitulo)
                else letras(cat, titulos)
            }
            pai.startsWith(LETRA) -> {
                val (chave, letra) = pai.removePrefix(LETRA).split(":", limit = 2)
                val cat = Cat.values().first { it.chave == chave }
                titulosDe(cat).filter { letraDe(it.alvo.titulo) == letra }.take(LIMITE).map(::itemDoTitulo)
            }
            pai.startsWith(SERIE) -> temporadas(alvoDe(pai.removePrefix(SERIE)))
            pai.startsWith(TEMPORADA) -> {
                val partes = pai.removePrefix(TEMPORADA).split("|")
                episodios(alvoDe(partes[0]), partes[1].toInt())
            }
            pai.startsWith(NOVELINHA) -> {
                val n = Novelinhas.carregar(ctx).firstOrNull { it.id == pai.removePrefix(NOVELINHA) } ?: return emptyList()
                (1..n.episodios).map { tocavel("$NOVEP${n.id}:$it", ctx.getString(R.string.celular_episodio_n, it), n.titulo, n.capa, MediaMetadata.MEDIA_TYPE_VIDEO) }
            }
            pai == RADIOS -> buildList {
                if (Radios.recentes(ctx).isNotEmpty()) add(pasta(ESTILO + "recentes", ctx.getString(R.string.radios_recentes)))
                val estilos = radios.groupBy { Radios.estiloDe(it) }
                Radios.ESTILOS.forEachIndexed { i, e -> if ((estilos[e]?.size ?: 0) >= 4) add(pasta(ESTILO + i, ctx.getString(e.titulo))) }
                if (radios.isNotEmpty()) add(pasta(TODAS, ctx.getString(R.string.celular_carro_todas)))
            }
            pai == ESTILO + "recentes" -> { val porNome = radios.associateBy { it.nome }; Radios.recentes(ctx).mapNotNull { porNome[it] }.map(::itemDaRadio) }
            pai.startsWith(ESTILO) -> { val e = Radios.ESTILOS.getOrNull(pai.removePrefix(ESTILO).toIntOrNull() ?: -1); radios.filter { Radios.estiloDe(it) == e }.map(::itemDaRadio) }
            pai == TODAS -> radios.sortedBy { Radios.chave(it.nome) }.take(LIMITE).map(::itemDaRadio)
            else -> emptyList()
        }
    }

    private fun letras(cat: Cat, titulos: List<Titulo>): List<MediaItem> {
        val porLetra = titulos.groupingBy { letraDe(it.alvo.titulo) }.eachCount()
        return porLetra.keys.sortedWith(compareBy({ it == "#" }, { it })).map { l ->
            pasta(LETRA + cat.chave + ":" + l, l, ctx.resources.getQuantityString(R.plurals.celular_titulos_n, porLetra[l]!!, porLetra[l]!!))
        }
    }

    // ---------- canais, rádios, jogos ----------

    private fun itemDoCanal(c: Channel): MediaItem? {
        if (c.sources.isEmpty()) return null
        fontes[CANAL + c.name] = c.sources
        // No carro aparece o que passa agora (do guia), como na lista de canais.
        val agora = Epg.nowNext(c.name)?.first?.title
        val linha = if (agora.isNullOrBlank()) Categorias.de(c) else agora
        return tocavel(CANAL + c.name, c.name, linha, c.logo, MediaMetadata.MEDIA_TYPE_TV_CHANNEL, c.sources.first().url)
    }

    private fun itemDaRadio(r: Radios.Radio) = tocavel(RADIO + r.url, r.nome,
        Radios.estiloDe(r)?.let { ctx.getString(it.titulo) } ?: ctx.getString(R.string.celular_radios), r.logo, MediaMetadata.MEDIA_TYPE_RADIO_STATION, r.url)

    private suspend fun eventos(): List<MediaItem> {
        val agora = System.currentTimeMillis()
        val jogos = runCatching { AgendaDeJogos.buscar(false) }.getOrNull().orEmpty() // (o serviço já roda em IO)
            .filter { it.canal != null && !it.acabou(agora) }.sortedBy { it.inicio }
        return jogos.mapNotNull { j ->
            val c = j.canal ?: return@mapNotNull null
            val item = itemDoCanal(c) ?: return@mapNotNull null
            val estado = if (j.aoVivo(agora)) ctx.getString(R.string.celular_connect_ao_vivo) + (j.placar.takeIf { it.isNotBlank() }?.let { " $it" } ?: "")
                         else AgendaDeJogos.quando(ctx, j.inicio, agora)
            // O mesmo canal, com o jogo no título: o carro mostra "Casa x Fora" e toca o canal.
            item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setTitle(j.titulo)
                .setArtist(listOf(estado, c.name).joinToString(" · ")).build()).build()
        }
    }

    // ---------- séries ----------

    private suspend fun resolvido(a: Alvo): Titulos.Resolvido? = runCatching { Titulos.resolver(ctx, a) }.getOrNull()

    private suspend fun temporadas(a: Alvo): List<MediaItem> {
        val r = resolvido(a) ?: return emptyList()
        val com = r.episodios.filter { it.temFontes }
        return com.map { it.temporada }.distinct().sorted().map { t ->
            pasta(TEMPORADA + alvoCod(a) + "|$t", ctx.getString(R.string.celular_temporada_n, t),
                ctx.resources.getQuantityString(R.plurals.celular_episodios_n, com.count { it.temporada == t }, com.count { it.temporada == t }))
        }
    }

    private suspend fun episodios(a: Alvo, temporada: Int): List<MediaItem> {
        val r = resolvido(a) ?: return emptyList()
        return r.episodios.filter { it.temporada == temporada && it.temFontes }.sortedBy { it.numero }.map { e ->
            tocavel(VOD + alvoCod(a) + "|$temporada|${e.numero}", ctx.getString(R.string.celular_episodio_n, e.numero), Generos.semAno(a.titulo),
                Generos.capa(a.titulo, true), MediaMetadata.MEDIA_TYPE_VIDEO)
        }
    }

    // ---------- continuar ----------

    private suspend fun continuar(): List<MediaItem> {
        val saida = mutableListOf<MediaItem>()
        for (a in runCatching { Progresso.emAndamento(ctx) }.getOrDefault(emptyList()).take(30)) {
            val e = a.endereco ?: continue
            val alvo = Alvo(e.titulo, e.serie, e.letra, e.ano, e.colecao, e.tmdbId)
            val t = if (a.terminado) a.temporada else a.temporada
            val ep = if (a.terminado) a.episodio + 1 else a.episodio
            saida += tocavel(VOD + alvoCod(alvo) + "|${if (e.serie) t else 0}|${if (e.serie) ep else 0}",
                if (e.serie) "${Generos.semAno(e.titulo)} · T$t E$ep" else Generos.semAno(e.titulo),
                ctx.getString(R.string.celular_carro_retomar), Generos.capa(e.titulo, e.serie))
        }
        val porNome = Radios.locais(ctx).associateBy { it.nome }
        Radios.recentes(ctx).mapNotNull { porNome[it] }.take(10).forEach { saida += itemDaRadio(it) }
        return saida
    }

    // ---------- tocar ----------

    /** O endereço para tocar de um mapa versão -> endereços: a versão preferida primeiro, e o dinâmico já resolvido. */
    private suspend fun enderecoDe(f: Map<String, List<String>>): String? {
        val primeira = Preferencias.versao
        val todos = (f[primeira].orEmpty() + f.values.flatten()).distinct()
        for (u in todos) {
            val real = if (Playback.ehEnderecoDinamico(u)) Playback.resolverDinamica(u) ?: continue else u
            if (real.isNotBlank()) return real
        }
        return null
    }

    /** Um item do catálogo pronto para tocar (com endereço), ou nulo. Guarda a fonte para o player achar. */
    suspend fun resolver(item: MediaItem): MediaItem? {
        val id = item.mediaId
        if (item.localConfiguration != null && fontes.containsKey(id)) return item
        return when {
            id.startsWith(RADIO) -> item.localConfiguration?.let { item } ?: itemDaRadio(
                Radios.locais(ctx).firstOrNull { it.url == id.removePrefix(RADIO) } ?: Radios.Radio(item.mediaMetadata.title?.toString() ?: "Rádio", id.removePrefix(RADIO), null))
            id.startsWith(CANAL) -> canais().firstOrNull { it.name == id.removePrefix(CANAL) }?.let(::itemDoCanal)
                ?.let { base -> if (item.mediaMetadata.title != null) base.buildUpon().setMediaMetadata(item.mediaMetadata).build() else base }
            id.startsWith(VOD) -> {
                val p = id.removePrefix(VOD).split("|")
                val alvo = alvoDe(p[0]); val t = p.getOrNull(1)?.toIntOrNull() ?: 0; val e = p.getOrNull(2)?.toIntOrNull() ?: 0
                val r = resolvido(alvo) ?: return null
                val ep = if (alvo.serie) r.episodio(t, e) else null
                val f = (if (alvo.serie) ep?.fontes else r.filme?.fontes) ?: return null
                val url = enderecoDe(f) ?: return null
                fontes[id] = listOf(Source(url))
                runCatching { Progresso.posicao(ctx, r.chave(ep)) }.getOrDefault(0L).takeIf { it > 30_000 }?.let { inicios[id] = it - 5_000 }
                item.buildUpon().setUri(url).build()
            }
            id.startsWith(NOVEP) -> {
                val (nid, n) = id.removePrefix(NOVEP).split(":")
                val nov = Novelinhas.carregar(ctx).firstOrNull { it.id == nid } ?: return null
                val url = Novelinhas.url(nov, n.toInt())
                fontes[id] = listOf(Source(url))
                item.buildUpon().setUri(url).build()
            }
            else -> null
        }
    }

    // ---------- busca ----------

    suspend fun buscar(termo: String): List<MediaItem> {
        val q = norm(termo).trim()
        if (q.length < 2) return emptyList()
        val saida = mutableListOf<MediaItem>()
        canais().filter { norm(it.name).contains(q) }.take(15).mapNotNull(::itemDoCanal).forEach { saida += it }
        Radios.locais(ctx).filter { norm(it.nome).contains(q) }.take(15).forEach { saida += itemDaRadio(it) }
        runCatching { Vod.buscar(ctx, termo, 30) }.getOrDefault(emptyList())
            .forEach { saida += itemDoTitulo(Titulo(Alvo(it.titulo, it.serie, it.letra, it.ano))) }
        runCatching { Vod.buscarColecoes(ctx, termo) }.getOrDefault(emptyList()).take(10)
            .forEach { (tipo, c) -> saida += itemDoTitulo(Titulo(Alvo(c.titulo, true, "", c.ano, tipo, c.tmdbId.toIntOrNull() ?: 0))) }
        if (Novelinhas.visivel(ctx)) Novelinhas.carregar(ctx).filter { norm(it.titulo).contains(q) }.take(10)
            .forEach { saida += itemDoTitulo(Titulo(Alvo(it.titulo, true, "novelinha", "", "novelinha:" + it.id), it.capa)) }
        return saida
    }

    /** O item pronto para tocar: pelo id, ou (pedido por voz) pelo texto da busca. */
    suspend fun pronto(item: MediaItem): MediaItem? {
        val busca = item.requestMetadata.searchQuery ?: item.requestMetadata.extras?.getString("android.intent.extra.focus")
        return if (!busca.isNullOrBlank() && item.mediaId.isEmpty()) deVoz(busca) else resolver(item)
    }

    /** Pedido por voz ("tocar Globo no Saimo"): o melhor item que dá para tocar já; série vira o episódio de onde parou ou o primeiro. */
    suspend fun deVoz(termo: String): MediaItem? {
        val achados = buscar(termo)
        val direto = achados.firstOrNull { it.mediaMetadata.isPlayable == true }
        if (direto != null) return resolver(direto)
        val pastaDaSerie = achados.firstOrNull { it.mediaId.startsWith(SERIE) } ?: return null
        val alvo = alvoDe(pastaDaSerie.mediaId.removePrefix(SERIE))
        val r = resolvido(alvo) ?: return null
        val anda = runCatching { Progresso.emAndamento(ctx) }.getOrDefault(emptyList()).firstOrNull { it.endereco?.titulo == alvo.titulo }
        val ep = (anda?.let { r.episodio(it.temporada, if (it.terminado) it.episodio + 1 else it.episodio) }) ?: r.episodios.firstOrNull { it.temFontes } ?: return null
        return resolver(tocavel(VOD + alvoCod(alvo) + "|${ep.temporada}|${ep.numero}", Generos.semAno(alvo.titulo), null))
    }
}
