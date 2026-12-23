package com.example.animetv

import androidx.annotation.DrawableRes

/** Lo mínimo que necesita una tarjeta con imagen. */
interface CardItem {
    val title: String
    val image: String
    val subtitle: String? get() = null
}

data class Anime(
    override val title: String,
    val url: String,
    override val image: String,
    val section: String = "",
    val rating: String = "",
    val year: String = "",
    val status: String = "",
    val type: String = "",
    val genres: List<String> = emptyList()
) : CardItem {
    val isEpisode: Boolean get() = SiteConfig.isEpisodeUrl(url)
    override val subtitle: String?
        get() = if (isEpisode) SiteConfig.episodeNumber(url)?.let { "Episodio $it" } else null
}

data class Episode(
    override val title: String,
    val url: String,
    override val image: String,
    val number: Int?
) : CardItem {
    override val subtitle: String? get() = number?.let { "Episodio $it" }
    val label: String get() = number?.let { "EP $it" } ?: title
}

data class AnimeDetails(
    val title: String,
    val synopsis: String,
    val poster: String,
    val backdrop: String,
    val genres: List<String>,
    val episodes: List<Episode>
)

data class Genre(val name: String, val url: String)

/** Lo que se detecta automáticamente del menú del sitio. */
data class SiteMap(
    val libraryUrl: String?,
    val searchAction: String?,
    val searchParam: String?,
    val genres: List<Genre>,
    val categories: List<Genre> = emptyList()
)

data class Home(val catalog: List<Anime>, val siteMap: SiteMap)

data class ListPage(val items: List<Anime>, val nextUrl: String?)

/** Tarjetas de menú: Biblioteca, Buscar, Historial, géneros, búsquedas recientes... */
data class MenuCard(val kind: Kind, val label: String, @DrawableRes val icon: Int, val url: String? = null) {
    enum class Kind { LIBRARY, SEARCH, GENRE, HISTORY, RANDOM, REFRESH, QUERY, UPDATE, HOME, FAVORITES }
}

/** Tarjeta de la fila "Continuar viendo". */
data class ContinueItem(val progress: WatchProgress) : CardItem {
    override val title: String get() = progress.animeTitle
    override val image: String get() = progress.animeImage
    override val subtitle: String
        get() {
            val ep = progress.episodeNumber?.let { "Ep $it" } ?: progress.episodeTitle
            return when {
                progress.finished -> "$ep · Visto"
                progress.positionMs > 0 -> "$ep · ${formatTime(progress.positionMs)}"
                else -> ep
            }
        }
}

/** Enlace directo a un video (.m3u8 / .mp4) + cabeceras para pedirlo. */
data class MediaHit(val url: String, val headers: Map<String, String>) {
    val isHls: Boolean get() = url.contains(".m3u8", ignoreCase = true)
}

data class WatchProgress(
    val episodeUrl: String,
    val episodeTitle: String,
    val episodeNumber: Int?,
    val animeUrl: String,
    val animeTitle: String,
    val animeImage: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    val fraction: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val finished: Boolean
        get() = durationMs > 0 && positionMs >= durationMs * 0.92

    /** Agrupa los episodios de un mismo anime. */
    val groupKey: String get() = SiteConfig.urlKey(animeUrl.ifBlank { episodeUrl })

    companion object {
        fun of(anime: Anime?, ep: Episode, positionMs: Long, durationMs: Long, at: Long) = WatchProgress(
            episodeUrl = ep.url,
            episodeTitle = ep.title,
            episodeNumber = ep.number,
            animeUrl = anime?.url.orEmpty(),
            animeTitle = anime?.title?.takeIf { it.isNotBlank() } ?: ep.title,
            animeImage = anime?.image?.takeIf { it.isNotBlank() } ?: ep.image,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAt = at
        )
    }
}
