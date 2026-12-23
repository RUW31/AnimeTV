package com.example.animetv

import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

/**
 * Todo lo que depende del HTML del sitio vive aquí.
 * Casi todo se detecta solo; los valores vacíos son "automático".
 *
 * Consejo: abre el sitio en Chrome de escritorio, F12 > Elements, y prueba
 * cada script pegándolo en la consola antes de compilar.
 */
object SiteConfig {

    /** Página principal que se scrapea para armar las filas. */
    const val BASE_URL = "https://animev1.com/"

    val HOST: String = URI(BASE_URL).host.removePrefix("www.")

    /** URL de la biblioteca / directorio. Vacío = se detecta sola desde el menú del sitio. */
    const val LIBRARY_URL = ""

    /** Plantilla de búsqueda con {q}, p. ej. "https://sitio.com/buscar?q={q}". Vacío = se detecta el formulario. */
    const val SEARCH_URL = ""

    /** Selector CSS opcional de cada tarjeta (p. ej. "article.anime"). Vacío = heurística automática. */
    const val CARD_SELECTOR = ""

    /** Regex que identifica las URL de episodios (se evalúa sobre la ruta del enlace). */
    const val EPISODE_PATTERN = """episodio|episode|capitulo|/ep-?\d+|/ver/"""

    /** Regex que identifica enlaces de géneros / categorías. */
    const val GENRE_PATTERN = """/(g[eé]neros?|genres?|categor[ií]as?|category|categories|tags?)/"""

    val EPISODE_REGEX = Regex(EPISODE_PATTERN, RegexOption.IGNORE_CASE)

    fun isEpisodeUrl(url: String): Boolean =
        EPISODE_REGEX.containsMatchIn(runCatching { URI(url).path }.getOrNull() ?: url)

    private val LAST_NUMBER_REGEX = Regex("""(\d+)(?!.*\d)""")
    private val EPISODE_FOLDER_REGEX =
        Regex("""^(https?://[^/]+/.+?)/(?:episodios?|cap[ií]tulos?|episodes?)/.+$""", RegexOption.IGNORE_CASE)
    private val EPISODE_SUFFIX_REGEX =
        Regex("""\s*[-–:|]?\s*\b(episodio|episode|cap[ií]tulo|ep\.?)\s*\d+.*$""", RegexOption.IGNORE_CASE)

    fun episodeNumber(url: String): Int? =
        LAST_NUMBER_REGEX.find(url.trimEnd('/'))?.value?.toIntOrNull()

    /** Ficha a la que pertenece un episodio ("/anime/x/episodio/5" -> "/anime/x"). Vacío si no se puede saber. */
    fun animeUrlOf(episodeUrl: String): String =
        EPISODE_FOLDER_REGEX.find(episodeUrl)?.groupValues?.get(1).orEmpty()

    /** "One Piece Episodio 12" -> "One Piece". */
    fun animeTitleOf(episodeTitle: String): String =
        episodeTitle.replace(EPISODE_SUFFIX_REGEX, "").trim().ifBlank { episodeTitle }

    /**
     * Identifica una página sin el dominio, para que favoritos y progreso
     * no se pierdan si el sitio cambia de dirección.
     */
    fun urlKey(url: String): String = runCatching {
        val u = URI(url)
        val path = u.path.orEmpty().trimEnd('/')
        if (path.isEmpty()) url else path + (u.query?.let { "?$it" } ?: "")
    }.getOrDefault(url).lowercase()

    /** Captura de un episodio (/screenshots/ID/EP.jpg) o fondo (/backdrops/ID.jpg) del CDN del sitio. */
    private val EPISODE_IMAGE_REGEX =
        Regex("""^(https?://[^/]+)/(?:screenshots/(\d+)/[^/]+|backdrops/(\d+))\.(\w+)$""", RegexOption.IGNORE_CASE)

    /** Portada oficial del anime a partir de la captura de un episodio. Las demás imágenes quedan igual. */
    fun posterOf(image: String): String {
        val m = EPISODE_IMAGE_REGEX.find(image) ?: return image
        val (cdn, shot, backdrop, ext) = m.destructured
        return "$cdn/covers/${shot.ifEmpty { backdrop }}.$ext"
    }

    private val COVER_REGEX = Regex("""^(https?://[^/]+)/covers/(\d+)\.(\w+)$""", RegexOption.IGNORE_CASE)

    /** Imagen panorámica del anime a partir de su portada. Vacío si no se puede saber (no todos la tienen). */
    fun bannerOf(cover: String): String =
        COVER_REGEX.find(cover)?.destructured?.let { (cdn, id, ext) -> "$cdn/backdrops/$id.$ext" }.orEmpty()

    /** Un género que se muestra como fila en Inicio o como tarjeta en "Explorar géneros". */
    class HomeGenre(val slug: String, val name: String, val hasRow: Boolean)

    val HOME_GENRES = listOf(
        HomeGenre("accion", "Acción", true),
        HomeGenre("aventura", "Aventura", true),
        HomeGenre("romance", "Romance", true),
        HomeGenre("ciencia-ficcion", "Ciencia ficción", true),
        HomeGenre("comedia", "Comedia", true),
        HomeGenre("fantasia", "Fantasía", true),
        HomeGenre("misterio", "Misterio", true),
        HomeGenre("deportes", "Deportes", true),
        HomeGenre("drama", "Drama", false),
        HomeGenre("isekai", "Isekai", false),
        HomeGenre("terror", "Terror", false),
        HomeGenre("sobrenatural", "Sobrenatural", false),
        HomeGenre("escolares", "Escolares", false),
        HomeGenre("mecha", "Mecha", false),
        HomeGenre("musica", "Música", false),
        HomeGenre("psicologico", "Psicológico", false),
        HomeGenre("samurai", "Samuráis", false),
        HomeGenre("recuentos-de-la-vida", "Vida diaria", false)
    )

    fun genreUrl(origin: String, slug: String): String = "$origin/genero/$slug"
    fun moviesUrl(origin: String): String = "$origin/directorio?type=Pel%C3%ADcula&sort=rating"
    fun ovasUrl(origin: String): String = "$origin/directorio?type=OVA&sort=rating"

    /** Listados de Inicio. [page] cambia cada día para que las filas de géneros no sean siempre iguales. */
    fun homeLists(origin: String, page: Int): Map<String, String> = buildMap {
        put(LIST_TOP, "$origin/directorio?sort=rating")
        put(LIST_AIRING, "$origin/directorio?status=airing&sort=rating")
        put(LIST_MOVIES, moviesUrl(origin))
        put(LIST_OVAS, ovasUrl(origin))
        HOME_GENRES.filter { it.hasRow }.forEach {
            put(LIST_GENRE + it.slug, "$origin/directorio?genre=${it.slug}&type=TV+Anime&sort=rating&page=$page")
        }
    }

    const val LIST_TOP = "top"
    const val LIST_AIRING = "airing"
    const val LIST_MOVIES = "movies"
    const val LIST_OVAS = "ovas"
    const val LIST_GENRE = "genre:"

    /** Oculta el contenido para adultos (18+) que el catálogo del sitio mezcla con el resto. */
    private const val HIDE_ADULT = true
    private val ADULT_IMAGE_HOSTS = listOf("hentaila")

    fun isHidden(anime: Anime): Boolean =
        HIDE_ADULT && ADULT_IMAGE_HOSTS.any { anime.image.contains(it, ignoreCase = true) }

    /** Dominios de publicidad que el WebView bloquea (acelera la carga y evita popups). */
    private val AD_HOSTS = listOf(
        "doubleclick.net", "googlesyndication.com", "googletagmanager.com",
        "google-analytics.com", "popads.net", "popcash.net", "adsterra",
        "propellerads", "exoclick", "juicyads", "onclicka", "hilltopads"
    )

    fun isAd(url: String): Boolean = AD_HOSTS.any { url.contains(it, ignoreCase = true) }

    /** Arma la URL de búsqueda con la plantilla manual o con el formulario detectado. */
    fun searchUrl(map: SiteMap?, query: String): String? {
        val q = URLEncoder.encode(query, "UTF-8")
        if (SEARCH_URL.isNotBlank()) return SEARCH_URL.replace("{q}", q)
        val action = map?.searchAction ?: return null
        val param = map.searchParam ?: return null
        val sep = if (action.contains('?')) "&" else "?"
        return "$action$sep$param=$q"
    }

    private fun jsRegex(pattern: String) = pattern.replace("/", "\\/")

    // ---------------------------------------------------------------------
    // JavaScript inyectado. evaluateJavascript entrega el valor devuelto ya
    // serializado como JSON.
    // ---------------------------------------------------------------------

    /**
     * Función JS `cards(doc)`: lee las tarjetas de anime de un documento, sea la página abierta
     * o una descargada con fetch. Devuelve [{title, url, image, section, rating, year, status, type, genres}].
     */
    private val JS_CARDS: String = """
          function abs(u) { try { return u ? new URL(u, location.href).href : ''; } catch (e) { return ''; } }
          function clean(t) { return (t || '').replace(/\s+/g, ' ').trim(); }
          function info(n, a) {
            var box = n.closest('article') || a.closest('article') || n;
            var all = clean(box.textContent);
            var m = box.querySelector('[class*="meta"]');
            var meta = m ? clean(m.textContent) : '';
            var r = all.match(/[★⭐]\s*(\d+(?:\.\d+)?)/);
            var y = meta.match(/\b(?:19|20)\d{2}\b/);
            var ty = box.querySelector('[class*="card-type"]');
            var g = [];
            box.querySelectorAll('[class*="genres"] a, [class*="genres"] span').forEach(function (e) {
              var t = clean(e.textContent);
              if (t && t.length < 25 && g.indexOf(t) < 0) g.push(t);
            });
            return {
              rating: r && parseFloat(r[1]) > 0 ? r[1] : '', year: y ? y[0] : '',
              status: /airing|en emisi/i.test(meta) ? 'En emisión' : (/finish|finaliz/i.test(meta) ? 'Finalizado' : ''),
              type: ty ? clean(ty.textContent) : '', genres: g.slice(0, 5)
            };
          }
          function cards(doc) {
            var sel = '__CARD_SELECTOR__';
            var nodes = doc.querySelectorAll(sel || 'a[href]');
            var out = [], seen = {};
            for (var i = 0; i < nodes.length; i++) {
              var n = nodes[i];
              var a = n.tagName === 'A' ? n : n.querySelector('a[href]');
              if (!a) continue;
              var img = n.querySelector('img') || a.querySelector('img');
              if (!img) continue;
              var href = abs(a.getAttribute('href'));
              if (!href || seen[href]) continue;
              var u = new URL(href);
              if (u.host !== location.host || u.pathname === '/') continue;
              var src = img.getAttribute('data-src') || img.getAttribute('data-lazy-src') ||
                        img.getAttribute('data-original') || img.getAttribute('src') || '';
              if (src.indexOf('data:') === 0) src = '';
              var title = clean(a.getAttribute('title') || img.getAttribute('alt') || a.textContent);
              if (title.length < 2) continue;
              var box = a.closest('section') || a.closest('[class*="section"]') || a.closest('[class*="row"]');
              var h = box ? box.querySelector('h1, h2, h3') : null;
              seen[href] = 1;
              var c = info(n, a);
              c.title = title.slice(0, 120);
              c.url = href;
              c.image = abs(src);
              c.section = h ? clean(h.textContent).slice(0, 60) : 'Recientes';
              out.push(c);
            }
            return out;
          }
    """.replace("__CARD_SELECTOR__", CARD_SELECTOR)

    /** Tarjetas de la página abierta. Sirve para portada, biblioteca y búsqueda. */
    val JS_CATALOG: String = """
        (function () {
          if (document.body) window.scrollTo(0, document.body.scrollHeight);
          $JS_CARDS
          return cards(document);
        })();
    """

    // -------------------------------------------------- Lecturas en segundo plano
    // evaluateJavascript no espera promesas: el resultado se deja en window.__animetv[token]
    // y la app lo recoge cuando está listo (ver ScraperWebView.collect).

    /** Descarga varios listados del sitio sin abrirlos. Resultado: {clave: [tarjetas]}. */
    fun jsFetchLists(token: String, lists: Map<String, String>): String = """
        (function () {
          $JS_CARDS
          var req = ${JSONObject(lists)}, keys = Object.keys(req), out = {}, left = keys.length;
          var box = window.__animetv = window.__animetv || {};
          function done() { if (--left <= 0) box['$token'] = out; }
          var next = 0;
          function run() {
            if (next >= keys.length) return;
            var k = keys[next++];
            fetch(req[k], { credentials: 'same-origin' })
              .then(function (r) { return r.ok ? r.text() : ''; })
              .then(function (t) { out[k] = t ? cards(new DOMParser().parseFromString(t, 'text/html')) : []; })
              .catch(function () { out[k] = []; })
              .then(function () { done(); run(); });
          }
          for (var i = 0; i < 4; i++) run();
          return 'ok';
        })();
    """

    /** Sinopsis y géneros de una ficha, sin abrirla. */
    fun jsFetchSynopsis(token: String, url: String): String = """
        (function () {
          var box = window.__animetv = window.__animetv || {};
          function clean(t) { return (t || '').replace(/\s+/g, ' ').trim(); }
          fetch(${JSONObject.quote(url)}, { credentials: 'same-origin' })
            .then(function (r) { return r.ok ? r.text() : ''; })
            .then(function (t) {
              var d = new DOMParser().parseFromString(t, 'text/html');
              var p = d.querySelector('[class*="synopsis" i], [class*="sinopsis" i], [itemprop="description"]');
              var g = [];
              d.querySelectorAll('[class*="genres" i] a').forEach(function (a) {
                var x = clean(a.textContent);
                if (x && x.length < 25 && g.indexOf(x) < 0) g.push(x);
              });
              box['$token'] = { synopsis: p ? clean(p.textContent) : '', genres: g.slice(0, 5) };
            })
            .catch(function () { box['$token'] = { synopsis: '', genres: [] }; });
          return 'ok';
        })();
    """

    /**
     * Las series largas traen los episodios por tandas de 50 (selector "1 - 50", "51 - 100"...).
     * Descarga las tandas que faltan. Resultado: [{title, url, image}].
     */
    fun jsFetchEpisodePages(token: String): String = """
        (function () {
          var box = window.__animetv = window.__animetv || {};
          var sel = document.querySelector('select[data-episode-range]');
          var holder = document.querySelector('[data-anime-slug]');
          if (!sel || !holder || sel.options.length < 2) return 0;
          var pages = [];
          for (var i = 0; i < sel.options.length; i++) if (!sel.options[i].defaultSelected) pages.push(sel.options[i].value);
          if (!pages.length) return 0;
          var base = '/anime/' + encodeURIComponent(holder.getAttribute('data-anime-slug')) + '/episodes/';
          var out = [], left = pages.length, next = 0;
          function run() {
            if (next >= pages.length) return;
            fetch(base + pages[next++], { headers: { 'Accept': 'text/html', 'X-Requested-With': 'XMLHttpRequest' }, credentials: 'same-origin' })
              .then(function (r) { return r.ok ? r.text() : ''; })
              .then(function (t) {
                new DOMParser().parseFromString(t, 'text/html').querySelectorAll('a[href*="/episodio/"]').forEach(function (a) {
                  var img = a.querySelector('img');
                  out.push({
                    title: (a.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80),
                    url: new URL(a.getAttribute('href'), location.href).href,
                    image: img ? (img.getAttribute('src') || '') : ''
                  });
                });
              })
              .catch(function () {})
              .then(function () { if (--left <= 0) box['$token'] = out; run(); });
          }
          for (var k = 0; k < 4; k++) run();
          return pages.length;
        })();
    """

    fun jsCollect(token: String): String =
        "(function () { var b = window.__animetv; return b && b['$token'] !== undefined ? b['$token'] : null; })();"

    /** Detecta en el menú del sitio: enlace a la biblioteca, formulario de búsqueda y géneros. */
    val JS_DISCOVER: String = """
        (function () {
          function abs(u) { try { return u ? new URL(u, location.href).href : ''; } catch (e) { return ''; } }
          function clean(t) { return (t || '').replace(/\s+/g, ' ').trim(); }
          var LIB_RE = /^(biblioteca|directorio|directorio anime|cat[aá]logo|animes?|lista de animes?|todos los animes|explorar|browse|library|anime list)$/i;
          var GENRE_RE = /__GENRE_RE__/i;
          var CAT_RE = /^(ovas?|onas?|pel[ií]culas?|donghuas?|especiales|en emisi[oó]n|finalizados)$/i;
          var lib = null, libScore = 0, genres = [], seenG = {}, cats = [], seenC = {};
          document.querySelectorAll('a[href]').forEach(function (a) {
            if (a.host !== location.host) return;
            var t = clean(a.textContent);
            if (LIB_RE.test(t)) {
              var s = /biblioteca/i.test(t) ? 3 : (/directorio|cat[aá]logo/i.test(t) ? 2 : 1);
              if (s > libScore) { lib = a.href; libScore = s; }
            }
            if (CAT_RE.test(t) && !seenC[t.toLowerCase()] && a.href.split('#')[0] !== location.href.split('#')[0]) {
              seenC[t.toLowerCase()] = 1;
              cats.push({ name: t, url: a.href });
            }
            if (GENRE_RE.test(a.pathname) && t && t.length < 25 && !seenG[t.toLowerCase()]) {
              seenG[t.toLowerCase()] = 1;
              genres.push({ name: t, url: a.href });
            }
          });
          if (!lib) {
            var p = document.querySelector('a[href*="biblioteca"], a[href*="directorio"], a[href*="catalogo"], a[href*="/animes"]');
            if (p && p.host === location.host) lib = p.href;
          }
          var search = null;
          var input = document.querySelector('form input[type="search"], form input[name="q"], form input[name="s"], form input[name="search"], form input[name="buscar"], form input[name="query"], form input[name="keyword"]');
          if (input && input.name && input.form) {
            search = { action: abs(input.form.getAttribute('action') || location.href), param: input.name };
          }
          return { library: lib, search: search, genres: genres.slice(0, 40), categories: cats };
        })();
    """.trimIndent().replace("__GENRE_RE__", jsRegex(GENRE_PATTERN))

    /** Ficha de un anime: título, sinopsis, póster, fondo, géneros y episodios. */
    val JS_DETAILS: String = """
        (function () {
          function abs(u) { try { return u ? new URL(u, location.href).href : ''; } catch (e) { return ''; } }
          function meta(p) {
            var m = document.querySelector('meta[property="' + p + '"], meta[name="' + p + '"]');
            return m ? (m.getAttribute('content') || '') : '';
          }
          function clean(t) { return (t || '').replace(/\s+/g, ' ').trim(); }
          var h1 = document.querySelector('h1');
          var title = clean(h1 ? h1.textContent : '') || clean(meta('og:title')).split(' | ')[0];
          var synopsis = '';
          document.querySelectorAll('[class*="sinopsis" i], [class*="synopsis" i], [class*="descrip" i], [class*="description" i], [itemprop="description"], [class*="resumen" i], [class*="overview" i]').forEach(function (e) {
            var t = clean(e.textContent);
            if (t.length > synopsis.length && t.length < 2500) synopsis = t;
          });
          if (synopsis.length < 40) synopsis = clean(meta('og:description') || meta('description')) || synopsis;
          var pimg = document.querySelector('[class*="poster" i] img, [class*="cover" i] img, [class*="portada" i] img, [class*="thumb" i] img, article img');
          var poster = pimg ? abs(pimg.getAttribute('data-src') || pimg.getAttribute('data-lazy-src') || pimg.getAttribute('src')) : '';
          if (poster.indexOf('data:') === 0) poster = '';
          var backdrop = abs(meta('og:image')) || poster;
          if (!poster) poster = backdrop;
          var GENRE_RE = /__GENRE_RE__/i, genres = [];
          var scopes = ['[class*="genres" i]', '[class*="generos" i]', '[class*="genre" i]', '[class*="genero" i]', 'main', 'article'];
          for (var s = 0; s < scopes.length && genres.length === 0; s++) {
            var box = document.querySelector(scopes[s]);
            if (!box) continue;
            box.querySelectorAll('a[href]').forEach(function (a) {
              if (a.host !== location.host || !GENRE_RE.test(a.pathname)) return;
              var t = clean(a.textContent);
              if (t && t.length < 25 && genres.indexOf(t) < 0) genres.push(t);
            });
          }
          var EP_RE = /__EP_RE__/i, eps = [], seen = {};
          document.querySelectorAll('a[href]').forEach(function (a) {
            var href = a.href;
            if (!href || seen[href] || a.host !== location.host || !EP_RE.test(a.pathname)) return;
            var img = a.querySelector('img');
            var src = img ? (img.getAttribute('data-src') || img.getAttribute('src') || '') : '';
            if (src.indexOf('data:') === 0) src = '';
            seen[href] = 1;
            eps.push({
              title: clean(a.getAttribute('title') || a.textContent || (img && img.getAttribute('alt'))).slice(0, 80),
              url: href,
              image: abs(src)
            });
          });
          return { title: title.slice(0, 120), synopsis: synopsis, poster: poster, backdrop: backdrop,
                   genres: genres.slice(0, 6), episodes: eps };
        })();
    """.trimIndent()
        .replace("__GENRE_RE__", jsRegex(GENRE_PATTERN))
        .replace("__EP_RE__", jsRegex(EPISODE_PATTERN))

    /** Enlace a la página siguiente de un listado (biblioteca, géneros, búsqueda). */
    val JS_NEXT_PAGE: String = """
        (function () {
          var a = document.querySelector('link[rel="next"], a[rel="next"], .pagination .next a, .pagination a.next, a.next, li.next > a, a[aria-label*="siguiente" i], a[aria-label*="next" i]');
          if (!a) {
            var all = document.querySelectorAll('a[href]');
            for (var i = 0; i < all.length; i++) {
              var t = (all[i].textContent || '').replace(/\s+/g, ' ').trim();
              if (/^(siguiente|next|»|›|>|>>|siguiente »|siguiente ›)$/i.test(t)) { a = all[i]; break; }
            }
          }
          return a && a.href ? [a.href] : [];
        })();
    """.trimIndent()

    /** Para listados con scroll infinito o botón "Cargar más". */
    val JS_LOAD_MORE: String = """
        (function () {
          var btns = document.querySelectorAll('button, a[href="#"], a[role="button"]');
          for (var i = 0; i < btns.length; i++) {
            var t = (btns[i].textContent || '').replace(/\s+/g, ' ').trim();
            if (/^(cargar m[aá]s|ver m[aá]s|mostrar m[aá]s|load more|show more|m[aá]s resultados)$/i.test(t)) {
              try { btns[i].click(); } catch (e) {}
              break;
            }
          }
          if (document.body) window.scrollTo(0, document.body.scrollHeight);
          return [];
        })();
    """.trimIndent()

    /**
     * Modo cine: hace que el reproductor (el iframe o <video> más grande de la página)
     * ocupe toda la pantalla. Solo cambia estilos de la página; no toca el video.
     */
    val JS_THEATER_ON: String = """
        (function () {
          var best = null, area = 0;
          document.querySelectorAll('iframe, video').forEach(function (e) {
            var r = e.getBoundingClientRect();
            var a = r.width * r.height;
            if (a > area && r.width > 200 && r.height > 120) { area = a; best = e; }
          });
          if (!best) return 'none';
          document.querySelectorAll('[data-animetv-theater]').forEach(function (e) {
            e.removeAttribute('data-animetv-theater');
          });
          best.setAttribute('data-animetv-theater', '1');
          var st = document.getElementById('animetv-theater');
          if (!st) {
            st = document.createElement('style');
            st.id = 'animetv-theater';
            (document.head || document.documentElement).appendChild(st);
          }
          st.textContent =
            '[data-animetv-theater]{position:fixed!important;top:0!important;left:0!important;' +
            'width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;' +
            'margin:0!important;border:0!important;transform:none!important;z-index:2147483647!important;' +
            'background:#000!important}html,body{overflow:hidden!important}';
          return 'on';
        })();
    """.trimIndent()

    val JS_THEATER_OFF: String = """
        (function () {
          var st = document.getElementById('animetv-theater');
          if (st) st.remove();
          document.querySelectorAll('[data-animetv-theater]').forEach(function (e) {
            e.removeAttribute('data-animetv-theater');
          });
          return 'off';
        })();
    """.trimIndent()
}
