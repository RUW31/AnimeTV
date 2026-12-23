package com.example.animetv

import java.util.Calendar
import java.util.Random

/** Cómo se dibujan las tarjetas de una fila. */
enum class RowStyle { POSTER, WIDE, TILE }

data class HomeRow(val key: String, val title: String, val style: RowStyle, val items: List<Any>)

/** Todo lo que Inicio necesita para armarse. No toca vistas ni red. */
class HomeFeed(
    private val home: Home?,
    private val lists: Map<String, List<Anime>>,
    private val origin: String,
    private val labels: Labels
) {
    /** Textos de las filas (vienen de strings.xml). */
    class Labels(
        val continueWatching: String,
        val newEpisodes: String,
        val recommended: String,
        val forYou: String,
        val favorites: String,
        val airing: String,
        val movies: String,
        val ovas: String,
        val genres: String
    )

    val isEmpty: Boolean get() = home?.catalog.isNullOrEmpty() && lists.isEmpty()

    fun rows(): List<HomeRow> {
        val out = ArrayList<HomeRow>()
        fun add(key: String, title: String, style: RowStyle, items: List<Any>) {
            if (items.isNotEmpty()) out.add(HomeRow(key, title, style, items))
        }

        val sections = home?.catalog.orEmpty().groupBy { it.section }.toList()
        val (episodes, others) = sections.partition { (_, items) -> items.count { it.isEpisode } * 2 > items.size }
        val top = lists[SiteConfig.LIST_TOP].orEmpty()

        add("continue", labels.continueWatching, RowStyle.WIDE, Store.continueWatching().map { ContinueItem(it) })
        add("episodes", labels.newEpisodes, RowStyle.POSTER, episodes.flatMap { it.second }.distinctBy { it.url })
        add("top", labels.recommended, RowStyle.POSTER, top)
        add("foryou", labels.forYou, RowStyle.POSTER, forYou(exclude = top))
        add("favorites", labels.favorites, RowStyle.POSTER, Store.favorites())
        add("airing", labels.airing, RowStyle.POSTER, lists[SiteConfig.LIST_AIRING].orEmpty())
        SiteConfig.HOME_GENRES.filter { it.hasRow }.forEach {
            add("genre:${it.slug}", it.name, RowStyle.POSTER, lists[SiteConfig.LIST_GENRE + it.slug].orEmpty())
        }
        add("movies", labels.movies, RowStyle.POSTER, lists[SiteConfig.LIST_MOVIES].orEmpty())
        add("ovas", labels.ovas, RowStyle.POSTER, lists[SiteConfig.LIST_OVAS].orEmpty())
        others.forEach { (section, items) -> add("site:$section", section, RowStyle.POSTER, items) }
        add("genres", labels.genres, RowStyle.TILE, SiteConfig.HOME_GENRES.map {
            MenuCard(MenuCard.Kind.GENRE, it.name, R.drawable.ic_genre, SiteConfig.genreUrl(origin, it.slug))
        })
        return out
    }

    /**
     * "Te podría interesar": puntúa los animes por los géneros que más ves y tienes en Mi lista.
     * Sin historial todavía, una selección variada de los mejores que cambia cada día.
     */
    private fun forYou(exclude: List<Anime>): List<Anime> {
        val seen = (Store.history().map { it.groupKey } + Store.favorites().map { SiteConfig.urlKey(it.url) }).toSet()
        val skip = seen + exclude.map { SiteConfig.urlKey(it.url) }
        val pool = lists.values.flatten().distinctBy { SiteConfig.urlKey(it.url) }
            .filter { SiteConfig.urlKey(it.url) !in skip }

        val saved = Store.savedGenres()
        val taste = HashMap<String, Int>()
        seen.forEach { key ->
            (saved[key] ?: Catalog.find(key)?.genres).orEmpty().forEach { taste[it] = (taste[it] ?: 0) + 1 }
        }
        if (taste.isEmpty()) {
            return pool.filter { (it.rating.toFloatOrNull() ?: 0f) >= 7.5f }.shuffled(Random(today())).take(ROW_SIZE)
        }
        val best = taste.values.max().toFloat()
        return pool.map { anime ->
            val match = anime.genres.sumOf { ((taste[it] ?: 0) / best).toDouble() } / maxOf(anime.genres.size, 2)
            anime to match * 10 + (anime.rating.toDoubleOrNull() ?: 0.0) / 2
        }.sortedByDescending { it.second }.take(ROW_SIZE).map { it.first }
    }

    /** Candidatos al banner: lo mejor en emisión y lo mejor valorado, mezclado de forma distinta cada día. */
    fun heroCandidates(): List<Anime> {
        val airing = lists[SiteConfig.LIST_AIRING].orEmpty().take(8)
            .filter { (it.rating.toFloatOrNull() ?: 0f) >= 7.5f }
        val pool = (airing + lists[SiteConfig.LIST_TOP].orEmpty()).distinctBy { SiteConfig.urlKey(it.url) }
        return pool.ifEmpty { home?.catalog.orEmpty().filter { !it.isEpisode } }.shuffled(Random(today()))
    }

    companion object {
        private const val ROW_SIZE = 20

        fun today(): Long = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000L + it.get(Calendar.DAY_OF_YEAR) }
    }
}
