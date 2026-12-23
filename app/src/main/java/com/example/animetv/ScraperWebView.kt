package com.example.animetv

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

/**
 * WebView "oculto" que lee los listados del sitio: va debajo de la UI (tapado y
 * sin foco) para que Chromium ejecute el JavaScript de la página con normalidad.
 *
 *  1. Carga páginas y espera a que terminen.
 *  2. Inyecta JavaScript (ver [SiteConfig]) y devuelve el resultado como JSON:
 *     catálogo, biblioteca, búsqueda y fichas de anime.
 *
 * Los videos NO pasan por aquí: se ven en [WebPlayerActivity] con el reproductor de la propia página.
 */
@SuppressLint("SetJavaScriptEnabled")
class ScraperWebView(context: Context) {

    val view: WebView = WebView(context)
    val userAgent: String

    @Volatile private var currentPage = ""
    @Volatile private var currentHost = ""
    private var pageFinished = CompletableDeferred<Unit>()

    /** La página no cargó (sin internet, sitio caído): no tiene sentido seguir esperando. */
    @Volatile private var pageFailed = false

    init {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG) // chrome://inspect en debug
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true // aquí no se reproduce nada
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            blockNetworkImage = true // no necesitamos píxeles, solo URLs
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = userAgentString.replace("; wv", "")
        }
        userAgent = view.settings.userAgentString
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        view.setBackgroundColor(0)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.webChromeClient = WebChromeClient()
        view.webViewClient = Client()
    }

    // ------------------------------------------------------------------ API

    /** Portada: filas de animes + biblioteca, buscador y géneros detectados en el menú. */
    suspend fun scrapeHome(): Home {
        loadPage(SiteConfig.BASE_URL)
        val catalog = pollList(SiteConfig.JS_CATALOG, timeoutMs = 25_000) { parseAnimeList(it) }
        val map = parseSiteMap(evalObject(SiteConfig.JS_DISCOVER))
        Log.d(TAG, "Inicio: ${catalog.size} animes, biblioteca=${map.libraryUrl}, géneros=${map.genres.size}, búsqueda=${map.searchAction}")
        if (catalog.isNotEmpty()) originOfPage()?.let { Store.origin = it }
        return Home(catalog.filterNot { SiteConfig.isHidden(it) }, map)
    }

    /** Una página de un listado (biblioteca, género o búsqueda) + enlace a la siguiente. */
    suspend fun scrapeListPage(url: String, timeoutMs: Long = 20_000): ListPage {
        var page = url
        repeat(MAX_EMPTY_PAGES) {
            loadPage(page)
            val items = pollList(SiteConfig.JS_CATALOG, timeoutMs) { parseAnimeList(it) }
            val visible = items.filterNot { SiteConfig.isHidden(it) }
            val next = nextPage(page)
            // Si toda la página estaba oculta, sigue con la siguiente.
            if (visible.isNotEmpty() || items.isEmpty() || next == null) return ListPage(visible, next)
            page = next
        }
        return ListPage(emptyList(), page)
    }

    /** Para listados sin paginación: pulsa "Cargar más" / hace scroll y vuelve a leer las tarjetas. */
    suspend fun loadMoreInPlace(): ListPage {
        val page = currentPage
        eval(SiteConfig.JS_LOAD_MORE)
        delay(2_500)
        val items = evalArray(SiteConfig.JS_CATALOG)?.let { parseAnimeList(it) }.orEmpty()
            .filterNot { SiteConfig.isHidden(it) }
        return ListPage(items, nextPage(page))
    }

    /** Ficha del anime: sinopsis, póster, géneros y episodios ordenados. */
    suspend fun scrapeDetails(animeUrl: String): AnimeDetails {
        loadPage(animeUrl)
        var obj: JSONObject? = null
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (pageFailed) {
                obj = null // sería la página de error de Chromium
                break
            }
            obj = evalObject(SiteConfig.JS_DETAILS)
            if ((obj?.optJSONArray("episodes")?.length() ?: 0) > 0) break
            delay(1_500)
        }
        val o = obj ?: JSONObject()
        val first = o.optJSONArray("episodes")?.let { parseEpisodes(it) }.orEmpty()
        val more = if (obj == null) emptyList() else fetchMoreEpisodes()
        val episodes = cleanEpisodes(animeUrl, (first + more).distinctBy { it.url })
        Log.d(TAG, "Ficha: ${episodes.size} episodios")
        return AnimeDetails(
            title = o.str("title"),
            synopsis = o.str("synopsis"),
            poster = SiteConfig.posterOf(o.str("poster")),
            backdrop = o.str("backdrop"),
            genres = o.optJSONArray("genres")?.strings().orEmpty(),
            episodes = episodes
        )
    }

    // ------------------------------------------------ Lecturas en segundo plano

    /** Dirección del sitio tras las redirecciones, p. ej. "https://sitio.com". */
    private fun originOfPage(): String? {
        val uri = Uri.parse(view.url ?: return null)
        val host = uri.host ?: return null
        return if (uri.scheme == "https" || uri.scheme == "http") "${uri.scheme}://$host" else null
    }

    /**
     * Cambia la página por una vacía con el mismo origen: el sitio deja de consumir
     * CPU, pero se pueden seguir descargando listados y sinopsis con fetch.
     */
    suspend fun park(origin: String) {
        val done = withContext(Dispatchers.Main) {
            val d = CompletableDeferred<Unit>()
            view.stopLoading()
            pageFinished = d
            pageFailed = false
            view.loadDataWithBaseURL("$origin/", "<html><body></body></html>", "text/html", "utf-8", "$origin/")
            d
        }
        withTimeoutOrNull(5_000) { done.await() }
    }

    /** Descarga varios listados a la vez. Las claves sin resultado no aparecen. */
    suspend fun fetchLists(lists: Map<String, String>): Map<String, List<Anime>> {
        val token = nextToken()
        eval(SiteConfig.jsFetchLists(token, lists))
        val raw = collect(token, 40_000) ?: return emptyMap()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        return lists.keys.associateWith { key ->
            o.optJSONArray(key)?.let { parseAnimeList(it) }.orEmpty().filterNot { SiteConfig.isHidden(it) }
        }.filterValues { it.isNotEmpty() }
    }

    /** Sinopsis y géneros de un anime; null si no se pudo leer. */
    suspend fun fetchSynopsis(url: String): Pair<String, List<String>>? {
        val token = nextToken()
        eval(SiteConfig.jsFetchSynopsis(token, url))
        val o = collect(token, 12_000)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        return o.str("synopsis") to o.optJSONArray("genres")?.strings().orEmpty()
    }

    private suspend fun fetchMoreEpisodes(): List<Episode> {
        val token = nextToken()
        val pages = eval(SiteConfig.jsFetchEpisodePages(token)).toIntOrNull() ?: 0
        if (pages == 0) return emptyList()
        val raw = collect(token, 25_000) ?: return emptyList()
        return runCatching { JSONArray(raw) }.getOrNull()?.let { parseEpisodes(it) }.orEmpty()
    }

    private var tokens = 0
    private fun nextToken() = "t${++tokens}"

    private suspend fun collect(token: String, timeoutMs: Long): String? = withTimeoutOrNull(timeoutMs) {
        var raw = eval(SiteConfig.jsCollect(token))
        while (raw == "null") {
            delay(200)
            raw = eval(SiteConfig.jsCollect(token))
        }
        raw
    }

    /** Detiene el sitio dejando una página en blanco. */
    fun stop() {
        view.stopLoading()
        view.loadUrl("about:blank")
    }

    fun destroy() {
        view.stopLoading()
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    // ------------------------------------------------------------ parsing

    private fun parseAnimeList(arr: JSONArray): List<Anime> = arr.objects().mapNotNull { o ->
        val title = o.str("title")
        val link = o.str("url")
        if (title.isBlank() || link.isBlank()) null
        else Anime(
            title = title,
            url = link,
            image = SiteConfig.posterOf(o.str("image")),
            section = o.str("section").ifBlank { "Recientes" },
            rating = o.str("rating"),
            year = o.str("year"),
            status = o.str("status"),
            type = o.str("type"),
            genres = o.optJSONArray("genres")?.strings().orEmpty()
        )
    }

    private fun parseEpisodes(arr: JSONArray): List<Episode> = arr.objects().mapNotNull { o ->
        val link = o.str("url")
        if (link.isBlank()) return@mapNotNull null
        val n = SiteConfig.episodeNumber(link)
        Episode(
            title = o.str("title").replace(EPISODE_TAG_RE, "").ifBlank { "Episodio ${n ?: "?"}" },
            url = link,
            image = o.str("image"),
            number = n
        )
    }

    /** Quita enlaces a episodios de OTROS animes (sidebar, "recientes"...) y ordena por número. */
    private fun cleanEpisodes(animeUrl: String, all: List<Episode>): List<Episode> {
        val withoutSelf = all.filter { it.url != animeUrl }
        val slug = animeUrl.trimEnd('/').substringAfterLast('/')
        val own = if (slug.length >= 3) withoutSelf.filter { it.url.contains(slug, ignoreCase = true) } else emptyList()
        val list = own.ifEmpty { withoutSelf }
        return if (list.all { it.number != null }) list.sortedBy { it.number } else list
    }

    private fun parseSiteMap(o: JSONObject?): SiteMap {
        val search = o?.optJSONObject("search")
        return SiteMap(
            libraryUrl = SiteConfig.LIBRARY_URL.ifBlank { o?.str("library").orEmpty() }.ifBlank { null },
            searchAction = search?.str("action")?.ifBlank { null },
            searchParam = search?.str("param")?.ifBlank { null },
            genres = parseLinks(o, "genres"),
            categories = parseLinks(o, "categories")
        )
    }

    private fun parseLinks(o: JSONObject?, name: String): List<Genre> =
        o?.optJSONArray(name)?.objects().orEmpty()
            .map { Genre(it.str("name"), it.str("url")) }
            .filter { it.name.isNotBlank() && it.url.isNotBlank() }

    private suspend fun nextPage(current: String): String? =
        evalArray(SiteConfig.JS_NEXT_PAGE)?.strings()
            ?.firstOrNull { it.startsWith("http") && it.trimEnd('/') != current.trimEnd('/') }

    // ------------------------------------------------------------ internos

    private suspend fun loadPage(url: String, timeoutMs: Long = 20_000) {
        val done = withContext(Dispatchers.Main) {
            val d = CompletableDeferred<Unit>()
            pageFinished = d
            pageFailed = false
            currentPage = url
            currentHost = hostOf(url)
            view.loadUrl(url)
            d
        }
        withTimeoutOrNull(timeoutMs) { done.await() }
    }

    private suspend fun eval(script: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            view.evaluateJavascript(script) { result ->
                if (cont.isActive) cont.resume(result ?: "null")
            }
        }
    }

    private suspend fun evalArray(script: String): JSONArray? {
        val raw = eval(script)
        return try {
            JSONArray(raw)
        } catch (e: JSONException) {
            null
        }
    }

    private suspend fun evalObject(script: String): JSONObject? {
        val raw = eval(script)
        return try {
            JSONObject(raw)
        } catch (e: JSONException) {
            null
        }
    }

    /** Re-ejecuta el script cada 1.5 s hasta que devuelva algo (contenido cargado por JS / lazy-load). */
    private suspend fun <T> pollList(
        script: String,
        timeoutMs: Long,
        parse: (JSONArray) -> List<T>
    ): List<T> {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val list = evalArray(script)?.let(parse).orEmpty()
            if (list.isNotEmpty()) return list
            if (pageFailed) break
            delay(1_500)
        }
        return emptyList()
    }

    private inner class Client : WebViewClient() {

        override fun onPageFinished(v: WebView, url: String?) {
            pageFinished.complete(Unit)
        }

        override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                Log.w(TAG, "No cargó ${request.url}: ${error.description}")
                pageFailed = true
                pageFinished.complete(Unit)
            }
        }

        // Bloquea dominios de publicidad conocidos (carga más rápido).
        override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
            return if (SiteConfig.isAd(request.url.toString())) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else null
        }

        // Bloquea redirecciones de anuncios a otros dominios en el frame principal.
        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && request.isRedirect) return false
            val host = request.url.host.orEmpty()
            val allowed = host.endsWith(SiteConfig.HOST) ||
                (currentHost.isNotEmpty() && host.endsWith(currentHost))
            if (!allowed) Log.d(TAG, "Navegación bloqueada: ${request.url}")
            return !allowed
        }
    }

    companion object {
        private const val TAG = "Scraper"
        private val EPISODE_TAG_RE = Regex("""^E\d+\s+(?=Episodio)""") // "E1 Episodio 1"
        private const val MAX_EMPTY_PAGES = 5

        private fun hostOf(url: String): String =
            Uri.parse(url).host?.removePrefix("www.").orEmpty()
    }
}
