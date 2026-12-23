package com.example.animetv

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.Intent
import android.widget.Toast

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}

/** Lista de episodios que está reproduciendo el reproductor (para "siguiente episodio"). */
object PlaybackQueue {
    var anime: Anime? = null
        private set
    var episodes: List<Episode> = emptyList()
        private set

    fun set(anime: Anime?, episodes: List<Episode>) {
        this.anime = anime
        this.episodes = episodes
    }
}

/** Todo lo que la app ya vio del sitio: sirve para buscar sin conexión al buscador del sitio. */
object Catalog {
    private val known = LinkedHashMap<String, Anime>()

    fun remember(items: List<Anime>) {
        items.forEach { if (!it.isEpisode) known[SiteConfig.urlKey(it.url)] = it }
    }

    fun search(query: String): List<Anime> =
        known.values.filter { it.title.contains(query, ignoreCase = true) }.take(40)

    fun find(url: String): Anime? = known[SiteConfig.urlKey(url)]

    fun random(): Anime? = known.values.randomOrNull()
}

/** A dónde lleva cada tarjeta al pulsar OK. */
object Nav {

    fun open(activity: Activity, item: Any?) {
        when (item) {
            is Anime -> {
                if (item.isEpisode) {
                    // Tarjetas de "últimos episodios" de la portada: se reproducen directo.
                    val episode = Episode(item.title, item.url, item.image, SiteConfig.episodeNumber(item.url))
                    playSingle(activity, episode, animeOf(item), -1L)
                } else {
                    activity.startActivity(DetailsActivity.intent(activity, item))
                }
            }
            is ContinueItem -> {
                val p = item.progress
                if (p.animeUrl.isBlank()) {
                    playSingle(
                        activity,
                        Episode(p.episodeTitle, p.episodeUrl, p.animeImage, p.episodeNumber),
                        Anime(p.animeTitle, "", p.animeImage),
                        if (p.finished) 0L else p.positionMs
                    )
                } else {
                    activity.startActivity(DetailsActivity.intent(activity, Anime(p.animeTitle, p.animeUrl, p.animeImage)))
                }
            }
            is MenuCard -> when (item.kind) {
                MenuCard.Kind.SEARCH -> activity.startActivity(Intent(activity, SearchActivity::class.java))
                MenuCard.Kind.HISTORY -> activity.startActivity(
                    LibraryActivity.intent(activity, item.label, LibraryActivity.URL_HISTORY)
                )
                MenuCard.Kind.FAVORITES -> activity.startActivity(
                    LibraryActivity.intent(activity, item.label, LibraryActivity.URL_FAVORITES)
                )
                MenuCard.Kind.RANDOM -> Catalog.random()?.let { open(activity, it) }
                    ?: Toast.makeText(activity, R.string.random_empty, Toast.LENGTH_SHORT).show()
                MenuCard.Kind.REFRESH, MenuCard.Kind.QUERY, MenuCard.Kind.UPDATE, MenuCard.Kind.HOME -> Unit // los maneja su propia pantalla
                MenuCard.Kind.LIBRARY, MenuCard.Kind.GENRE -> {
                    val url = item.url
                    if (url.isNullOrBlank()) {
                        Toast.makeText(activity, R.string.library_missing, Toast.LENGTH_LONG).show()
                    } else {
                        activity.startActivity(LibraryActivity.intent(activity, item.label, url))
                    }
                }
            }
        }
    }

    /** El anime al que pertenece una tarjeta de episodio de la portada. */
    private fun animeOf(card: Anime): Anime =
        if (card.isEpisode) Anime(SiteConfig.animeTitleOf(card.title), SiteConfig.animeUrlOf(card.url), card.image)
        else card

    /** Menú al mantener pulsado OK sobre una tarjeta. [onChanged] refresca la pantalla que lo abrió. */
    fun showMenu(activity: Activity, item: Any, onChanged: () -> Unit) {
        val anime = when (item) {
            is Anime -> animeOf(item)
            is ContinueItem -> item.progress.let { Anime(it.animeTitle, it.animeUrl, it.animeImage) }
            else -> return
        }
        val options = ArrayList<Pair<Int, () -> Unit>>()
        if (anime.url.isNotBlank()) {
            options.add(R.string.menu_open_details to {
                activity.startActivity(DetailsActivity.intent(activity, anime))
            })
            val label = if (Store.isFavorite(anime.url)) R.string.action_fav_remove_menu else R.string.action_fav_add
            options.add(label to {
                Store.toggleFavorite(anime)
                onChanged()
            })
        }
        if (item is ContinueItem) {
            options.add(R.string.menu_hide_continue to {
                Store.hideFromContinue(item.progress)
                onChanged()
            })
            options.add(R.string.menu_forget to {
                Store.forget(item.progress)
                onChanged()
            })
        }
        showOptions(activity, anime.title, options)
    }

    fun showOptions(activity: Activity, title: String, options: List<Pair<Int, () -> Unit>>) {
        if (options.isEmpty()) return
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(options.map { activity.getString(it.first) }.toTypedArray()) { _, which ->
                options[which].second()
            }
            .show()
    }

    private fun playSingle(activity: Activity, episode: Episode, anime: Anime, startMs: Long) {
        PlaybackQueue.set(anime, listOf(episode))
        activity.startActivity(Playback.intent(activity, 0, startMs))
    }
}

/** Elige el reproductor: nativo para enlaces directos de video, web para páginas. */
object Playback {
    private val DIRECT_MEDIA = Regex("""\.(m3u8|mp4|mkv|webm)(\?|#|$)""", RegexOption.IGNORE_CASE)

    fun isDirectMedia(url: String): Boolean = DIRECT_MEDIA.containsMatchIn(url)

    fun intent(context: Context, index: Int, startMs: Long = -1L): Intent {
        val url = PlaybackQueue.episodes.getOrNull(index)?.url.orEmpty()
        return if (isDirectMedia(url)) PlayerActivity.intent(context, index, startMs)
        else WebPlayerActivity.intent(context, index)
    }
}
