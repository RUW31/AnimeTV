package com.example.animetv

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Datos guardados en la TV: favoritos, progreso de cada episodio y lo que se
 * detectó del sitio (biblioteca, buscador, géneros).
 */
object Store {

    private const val KEY_FAVORITES = "favorites"
    private const val KEY_PROGRESS = "progress"
    private const val KEY_SITEMAP = "sitemap"
    private const val KEY_CATALOG = "catalog"
    private const val KEY_LISTS = "home_lists"
    private const val KEY_LISTS_AT = "home_lists_at"
    private const val KEY_GENRES = "anime_genres"
    private const val KEY_ORIGIN = "origin"
    private const val KEY_HIDDEN = "hidden"
    private const val KEY_SEARCHES = "searches"
    private const val KEY_UPDATE_ASKED = "update_asked"
    private const val MAX_PROGRESS = 2000
    private const val MAX_CATALOG = 300
    private const val MAX_SEARCHES = 10

    private lateinit var prefs: SharedPreferences
    private var progressCache: List<WatchProgress>? = null

    /** Mismo progreso, indexado por episodio: las tarjetas lo consultan al dibujarse. */
    private var progressIndex: Map<String, WatchProgress> = emptyMap()

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("animetv", Context.MODE_PRIVATE)
    }

    /** Última versión nueva por la que ya se preguntó. */
    var updateAsked: Int
        get() = prefs.getInt(KEY_UPDATE_ASKED, 0)
        set(value) = prefs.edit().putInt(KEY_UPDATE_ASKED, value).apply()

    // ----------------------------------------------------------- Favoritos

    fun favorites(): List<Anime> =
        readArray(KEY_FAVORITES).objects().map { it.toAnime() }.filter { it.url.isNotBlank() }

    fun isFavorite(url: String): Boolean {
        val key = SiteConfig.urlKey(url)
        return favorites().any { SiteConfig.urlKey(it.url) == key }
    }

    /** Devuelve true si quedó en favoritos. */
    fun toggleFavorite(anime: Anime): Boolean {
        val list = favorites().toMutableList()
        val key = SiteConfig.urlKey(anime.url)
        val removed = list.removeAll { SiteConfig.urlKey(it.url) == key }
        if (!removed) list.add(0, anime)
        writeArray(KEY_FAVORITES, list.map { it.toJson() })
        return !removed
    }

    // ------------------------------------------------------------ Progreso

    private fun allProgress(): List<WatchProgress> =
        progressCache ?: readArray(KEY_PROGRESS).objects().mapNotNull { it.toProgress() }.also { cache(it) }

    private fun cache(list: List<WatchProgress>) {
        progressCache = list
        val index = HashMap<String, WatchProgress>(list.size * 2)
        list.forEach { p ->
            val key = SiteConfig.urlKey(p.episodeUrl)
            val old = index[key]
            if (old == null || p.updatedAt > old.updatedAt) index[key] = p
        }
        progressIndex = index
    }

    private fun writeProgress(list: List<WatchProgress>) {
        val trimmed = list.take(MAX_PROGRESS)
        cache(trimmed)
        writeArray(KEY_PROGRESS, trimmed.map { it.toJson() })
    }

    fun progress(episodeUrl: String): WatchProgress? {
        allProgress()
        return progressIndex[SiteConfig.urlKey(episodeUrl)]
    }

    fun isWatched(episodeUrl: String): Boolean = progress(episodeUrl)?.finished == true

    fun lastForAnime(animeUrl: String): WatchProgress? {
        if (animeUrl.isBlank()) return null
        val key = SiteConfig.urlKey(animeUrl)
        return allProgress().filter { SiteConfig.urlKey(it.animeUrl) == key }.maxByOrNull { it.updatedAt }
    }

    /** Último episodio tocado de cada anime, del más reciente al más antiguo. */
    fun history(): List<WatchProgress> =
        allProgress().sortedByDescending { it.updatedAt }.distinctBy { it.groupKey }

    /** Como [history], sin lo que se quitó a mano de la fila. */
    fun continueWatching(limit: Int = 20): List<WatchProgress> {
        val hidden = hidden()
        return history().filter { it.updatedAt > hidden.optLong(it.groupKey, 0L) }.take(limit)
    }

    /** Quita un anime de "Continuar viendo" sin borrar lo visto; reaparece si se vuelve a ver. */
    fun hideFromContinue(p: WatchProgress) {
        val hidden = hidden().put(p.groupKey, System.currentTimeMillis())
        prefs.edit().putString(KEY_HIDDEN, hidden.toString()).apply()
    }

    private fun hidden(): JSONObject = try {
        JSONObject(prefs.getString(KEY_HIDDEN, "{}") ?: "{}")
    } catch (e: JSONException) {
        JSONObject()
    }

    /** Borra todo lo visto de un anime. */
    fun forget(p: WatchProgress) = writeProgress(allProgress().filter { it.groupKey != p.groupKey })

    fun saveProgress(p: WatchProgress) = saveProgress(listOf(p))

    /** La lista va del más antiguo al más reciente. */
    private fun saveProgress(items: List<WatchProgress>) {
        val keys = items.mapTo(HashSet()) { SiteConfig.urlKey(it.episodeUrl) }
        writeProgress(items.reversed() + allProgress().filter { SiteConfig.urlKey(it.episodeUrl) !in keys })
    }

    /** Marca episodios (en orden) como vistos; el último queda como el más reciente. */
    fun markWatched(anime: Anime?, episodes: List<Episode>) {
        val now = System.currentTimeMillis()
        saveProgress(episodes.mapIndexed { i, ep ->
            WatchProgress.of(anime, ep, 1L, 1L, now - (episodes.size - 1 - i))
        })
    }

    fun markUnwatched(ep: Episode) {
        val key = SiteConfig.urlKey(ep.url)
        writeProgress(allProgress().filter { SiteConfig.urlKey(it.episodeUrl) != key })
    }

    // ------------------------------------------------------------- Portada

    /** Última portada leída, para abrir la app al instante. */
    fun saveHome(home: Home) {
        saveSiteMap(home.siteMap)
        writeArray(KEY_CATALOG, home.catalog.take(MAX_CATALOG).map { it.toJson() })
    }

    fun cachedHome(): Home? {
        val catalog = readArray(KEY_CATALOG).objects().map { it.toAnime() }.filter { it.url.isNotBlank() }
        val map = siteMap()
        return if (catalog.isEmpty() || map == null) null else Home(catalog, map)
    }

    /** Dirección real del sitio (puede redirigir a otro dominio). */
    var origin: String
        get() = prefs.getString(KEY_ORIGIN, null) ?: SiteConfig.BASE_URL.trimEnd('/')
        set(value) = prefs.edit().putString(KEY_ORIGIN, value).apply()

    /** Listados de Inicio: mejor valorados, en emisión, géneros, películas... */
    fun saveHomeLists(lists: Map<String, List<Anime>>) {
        val json = JSONObject()
        lists.forEach { (key, items) -> json.put(key, JSONArray(items.map { it.toJson() })) }
        prefs.edit().putString(KEY_LISTS, json.toString()).putLong(KEY_LISTS_AT, System.currentTimeMillis()).apply()
    }

    fun homeLists(): Map<String, List<Anime>> = try {
        val json = JSONObject(prefs.getString(KEY_LISTS, "{}") ?: "{}")
        json.keys().asSequence().associateWith { key ->
            json.optJSONArray(key)?.objects().orEmpty().map { it.toAnime() }.filter { it.url.isNotBlank() }
        }
    } catch (e: JSONException) {
        emptyMap()
    }

    val homeListsAge: Long get() = System.currentTimeMillis() - prefs.getLong(KEY_LISTS_AT, 0L)

    /** Géneros de los animes cuya ficha se abrió: sirven para recomendar. */
    fun saveGenres(animeUrl: String, genres: List<String>) {
        if (animeUrl.isBlank() || genres.isEmpty()) return
        prefs.edit().putString(KEY_GENRES, genresJson().put(SiteConfig.urlKey(animeUrl), JSONArray(genres)).toString()).apply()
    }

    fun savedGenres(): Map<String, List<String>> = genresJson().let { json ->
        json.keys().asSequence().associateWith { json.optJSONArray(it)?.strings().orEmpty() }
    }

    private fun genresJson(): JSONObject = try {
        JSONObject(prefs.getString(KEY_GENRES, "{}") ?: "{}")
    } catch (e: JSONException) {
        JSONObject()
    }

    // ------------------------------------------------- Búsquedas recientes

    fun recentSearches(): List<String> = readArray(KEY_SEARCHES).strings()

    fun addSearch(query: String) {
        val q = query.trim()
        if (q.length < 2) return
        val list = (listOf(q) + recentSearches().filter { !it.equals(q, ignoreCase = true) }).take(MAX_SEARCHES)
        prefs.edit().putString(KEY_SEARCHES, JSONArray(list).toString()).apply()
    }

    // ------------------------------------------------------------- SiteMap

    fun saveSiteMap(map: SiteMap) {
        prefs.edit().putString(KEY_SITEMAP, map.toJson().toString()).apply()
    }

    fun siteMap(): SiteMap? = prefs.getString(KEY_SITEMAP, null)?.let { raw ->
        try {
            JSONObject(raw).toSiteMap()
        } catch (e: JSONException) {
            null
        }
    }

    // ------------------------------------------------------------- Helpers

    private fun readArray(key: String): JSONArray = try {
        JSONArray(prefs.getString(key, "[]") ?: "[]")
    } catch (e: JSONException) {
        JSONArray()
    }

    private fun writeArray(key: String, items: List<JSONObject>) {
        prefs.edit().putString(key, JSONArray(items).toString()).apply()
    }
}

private fun Anime.toJson(): JSONObject =
    JSONObject().put("title", title).put("url", url).put("image", image).put("section", section)
        .put("rating", rating).put("year", year).put("status", status).put("type", type)
        .put("genres", JSONArray(genres))

private fun JSONObject.toAnime(): Anime =
    Anime(str("title"), str("url"), SiteConfig.posterOf(str("image")), str("section"),
        str("rating"), str("year"), str("status"), str("type"), optJSONArray("genres")?.strings().orEmpty())

private fun WatchProgress.toJson(): JSONObject = JSONObject()
    .put("ep", episodeUrl)
    .put("epTitle", episodeTitle)
    .put("num", episodeNumber ?: -1)
    .put("anime", animeUrl)
    .put("animeTitle", animeTitle)
    .put("img", animeImage)
    .put("pos", positionMs)
    .put("dur", durationMs)
    .put("at", updatedAt)

private fun JSONObject.toProgress(): WatchProgress? {
    val ep = str("ep")
    if (ep.isBlank()) return null
    return WatchProgress(
        episodeUrl = ep,
        episodeTitle = str("epTitle"),
        episodeNumber = optInt("num", -1).takeIf { it >= 0 },
        animeUrl = str("anime").ifBlank { SiteConfig.animeUrlOf(ep) },
        animeTitle = str("animeTitle"),
        animeImage = SiteConfig.posterOf(str("img")),
        positionMs = optLong("pos"),
        durationMs = optLong("dur"),
        updatedAt = optLong("at")
    )
}

private fun SiteMap.toJson(): JSONObject = JSONObject()
    .put("library", libraryUrl ?: JSONObject.NULL)
    .put("searchAction", searchAction ?: JSONObject.NULL)
    .put("searchParam", searchParam ?: JSONObject.NULL)
    .put("genres", genres.toJson())
    .put("categories", categories.toJson())

private fun List<Genre>.toJson(): JSONArray =
    JSONArray(map { JSONObject().put("name", it.name).put("url", it.url) })

private fun JSONObject.genreList(name: String): List<Genre> = optJSONArray(name)?.objects().orEmpty()
    .map { Genre(it.str("name"), it.str("url")) }
    .filter { it.name.isNotBlank() && it.url.isNotBlank() }

private fun JSONObject.toSiteMap(): SiteMap = SiteMap(
    libraryUrl = str("library").ifBlank { null },
    searchAction = str("searchAction").ifBlank { null },
    searchParam = str("searchParam").ifBlank { null },
    genres = genreList("genres"),
    categories = genreList("categories")
)
