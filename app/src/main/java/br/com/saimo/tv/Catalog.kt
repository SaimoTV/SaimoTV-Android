package br.com.saimo.tv

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

data class Source(
    val url: String,
    val referer: String? = null,
    val userAgent: String? = null,
    val keyId: String? = null,
    val key: String? = null,
    val quality: String? = null,
    /// O que diferencia a fonte das outras do canal ("Temporada 3"), quando o
    /// catálogo sabe; senão o app mostra o número dela.
    val nome: String? = null,
    val headers: Map<String, String> = emptyMap(),
    /// Playlist HLS sem ".m3u8" no endereço (descoberto ao abrir: canal de addon).
    val hls: Boolean = false,
) {
    val isDash: Boolean get() = url.contains(".mpd", ignoreCase = true)
    val isHls: Boolean get() = hls ||
        url.contains(".m3u8", ignoreCase = true) ||
            url.contains("/api/play/", ignoreCase = true) ||
            url.substringBefore('?').endsWith(".txt", ignoreCase = true)
}

data class Channel(
    val name: String,
    val logo: String? = null,
    val sources: List<Source>,
    val categoria: String? = null,
)
