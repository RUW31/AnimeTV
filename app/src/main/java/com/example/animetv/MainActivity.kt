package com.example.animetv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.activity.addCallback
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.BrowseFrameLayout
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Inicio: destacado arriba, filas por categorías debajo y menú lateral a la izquierda.
 *
 * Control remoto:
 *  - ▲ ▼ cambian de fila; desde la primera, ▲ sube al destacado.
 *  - ◀ ▶ recorren la fila; ◀ en la primera tarjeta abre el menú lateral.
 *  - ▶ en el último botón del destacado pasa al siguiente.
 *  - OK abre; mantener OK muestra las opciones de la tarjeta.
 *  - Atrás: menú o filas -> destacado -> salir.
 */
class MainActivity : ScraperHostActivity(R.layout.activity_home) {

    private enum class Zone { HERO, ROWS, RAIL }

    private lateinit var root: BrowseFrameLayout
    private lateinit var hero: HomeHero
    private lateinit var rail: HomeRail
    private lateinit var railView: ViewGroup
    private lateinit var heroActions: ViewGroup
    private lateinit var rowsClip: View
    private lateinit var rowsView: VerticalGridView
    private lateinit var rowsAdapter: HomeRowsAdapter

    private var home: Home? = null
    private var lists: Map<String, List<Anime>> = emptyMap()
    private var loading = false
    private var parked = false
    private var update: AppUpdate? = null

    private var firstRowKey: String? = null
    private var zone = Zone.HERO
    private var featured: List<Anime> = emptyList()
    private var featuredIndex = 0
    private var rotateJob: Job? = null
    private var infoJob: Job? = null
    private val synopses = HashMap<String, Pair<String, List<String>>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = findViewById(R.id.home_root)
        railView = findViewById(R.id.rail)
        heroActions = findViewById(R.id.hero_actions)
        rowsClip = findViewById(R.id.rows_clip)
        rowsView = findViewById(R.id.rows)
        hero = HomeHero(this)
        rail = HomeRail(railView, findViewById(R.id.rail_scrim)) { onMenu(it) }
        setupRows()
        setupHero()
        setupFocus()
        rail.setItems(menu())
        onBackPressedDispatcher.addCallback(this) {
            when (zone) {
                Zone.HERO -> finish()
                Zone.RAIL -> focusContent()
                Zone.ROWS -> focusHero()
            }
        }

        // Muestra al instante lo último guardado mientras se lee lo nuevo.
        home = Store.cachedHome()
        lists = Store.homeLists()
        if (home != null) onContent()
        load()
        checkUpdate()
    }

    override fun onResume() {
        super.onResume()
        // Al volver del reproductor o de una ficha, actualiza progreso y Mi lista.
        if (home != null) {
            renderRows()
            refreshHeroButtons()
        }
        Updater.resume(this)
        startRotation()
    }

    override fun onPause() {
        super.onPause()
        rotateJob?.cancel()
    }

    // ------------------------------------------------------------- Datos

    private fun load(manual: Boolean = false) {
        if (loading) return
        loading = true
        if (home == null) showStatus(getString(R.string.loading_catalog))
        else if (manual) toast(R.string.refreshing)
        lifecycleScope.launch {
            parked = false
            val fresh = scraper.scrapeHome()
            val origin = Store.origin
            scraper.park(origin)
            parked = true
            if (fresh.catalog.isNotEmpty()) {
                Store.saveHome(fresh)
                home = fresh
                hideStatus()
                onContent()
            }
            // Las filas por género se guardan y solo se vuelven a pedir cada cierto tiempo.
            if (fresh.catalog.isNotEmpty() && (manual || lists.isEmpty() || Store.homeListsAge > LISTS_MAX_AGE_MS)) {
                val page = (HomeFeed.today() % 3).toInt() + 1
                val got = scraper.fetchLists(SiteConfig.homeLists(origin, page))
                if (got.isNotEmpty()) {
                    lists = lists + got
                    Store.saveHomeLists(lists)
                    onContent()
                }
            }
            loading = false
            when {
                fresh.catalog.isNotEmpty() -> if (manual) toast(R.string.refreshed)
                home != null -> toast(R.string.offline_catalog)
                else -> showError(getString(R.string.no_results)) { load() }
            }
        }
    }

    private fun feed() = HomeFeed(
        home, lists, Store.origin,
        HomeFeed.Labels(
            continueWatching = getString(R.string.row_continue),
            newEpisodes = getString(R.string.row_new_episodes),
            recommended = getString(R.string.row_recommended),
            forYou = getString(R.string.row_for_you),
            favorites = getString(R.string.row_favorites),
            airing = getString(R.string.row_airing),
            movies = getString(R.string.row_movies),
            ovas = getString(R.string.row_ovas),
            genres = getString(R.string.row_genres)
        )
    )

    private fun onContent() {
        Catalog.remember(home?.catalog.orEmpty())
        lists.values.forEach { Catalog.remember(it) }
        renderRows()
        pickFeatured()
    }

    private fun renderRows() {
        rail.setItems(menu())
        rowsAdapter.submitList(feed().rows()) {
            // Con el foco en el destacado siempre asoma la primera fila. Si es nueva (p. ej. "Continuar
            // viendo" recién creada), la lista se recoloca entera: si no, se quedaría escondida arriba.
            val first = rowsAdapter.currentList.firstOrNull()?.key
            if (zone == Zone.HERO) {
                if (first != firstRowKey) rowsView.adapter = rowsAdapter
                rowsView.setSelectedPosition(0)
            }
            firstRowKey = first
            // Si la fila donde estabas desapareció, el foco no se queda en el aire.
            if (currentFocus == null && !isStatusVisible) focusContent()
        }
    }

    private fun checkUpdate() {
        lifecycleScope.launch {
            val found = Updater.check() ?: return@launch
            update = found
            rail.setItems(menu())
            if (Store.updateAsked < found.build && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                Updater.ask(this@MainActivity, found) { Updater.start(this@MainActivity, found) }
            }
        }
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------- Menú lateral

    private fun menu(): List<MenuCard> = buildList {
        val origin = Store.origin
        add(MenuCard(MenuCard.Kind.SEARCH, getString(R.string.menu_search), R.drawable.ic_search))
        add(MenuCard(MenuCard.Kind.HOME, getString(R.string.menu_home), R.drawable.ic_home))
        add(MenuCard(MenuCard.Kind.LIBRARY, getString(R.string.menu_library), R.drawable.ic_library, home?.siteMap?.libraryUrl))
        if (lists.containsKey(SiteConfig.LIST_MOVIES)) {
            add(MenuCard(MenuCard.Kind.LIBRARY, getString(R.string.row_movies), R.drawable.ic_movie, SiteConfig.moviesUrl(origin)))
        }
        add(MenuCard(MenuCard.Kind.FAVORITES, getString(R.string.row_favorites), R.drawable.ic_heart))
        add(MenuCard(MenuCard.Kind.HISTORY, getString(R.string.menu_history), R.drawable.ic_history))
        add(MenuCard(MenuCard.Kind.RANDOM, getString(R.string.menu_random), R.drawable.ic_random))
        add(MenuCard(MenuCard.Kind.REFRESH, getString(R.string.menu_refresh), R.drawable.ic_reload))
        if (update != null) add(MenuCard(MenuCard.Kind.UPDATE, getString(R.string.menu_update), R.drawable.ic_update))
    }

    private fun onMenu(item: MenuCard) {
        when (item.kind) {
            MenuCard.Kind.HOME -> focusHero()
            MenuCard.Kind.REFRESH -> {
                focusContent()
                load(manual = true)
            }
            MenuCard.Kind.UPDATE -> update?.let { Updater.start(this, it) }
            else -> Nav.open(this, item)
        }
    }

    // ------------------------------------------------------------- Filas

    private fun setupRows() {
        rowsAdapter = HomeRowsAdapter(
            onFocused = { row, item -> onCardFocused(row, item) },
            onClick = { Nav.open(this, it) },
            onLongClick = { item -> Nav.showMenu(this, item) { renderRows() } }
        )
        rowsView.itemAnimator = null
        rowsView.setItemViewCacheSize(4)
        // La fila activa siempre queda arriba, justo debajo de su información.
        rowsView.windowAlignment = BaseGridView.WINDOW_ALIGN_NO_EDGE
        rowsView.windowAlignmentOffset = 0
        rowsView.windowAlignmentOffsetPercent = BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED
        rowsView.itemAlignmentOffsetPercent = 0f
        rowsView.adapter = rowsAdapter
        rowsClip.translationY = resources.getDimension(R.dimen.home_hero_extra)
    }

    /** Al detenerse sobre una tarjeta, arriba aparecen sus datos y poco después su sinopsis. */
    private fun onCardFocused(row: HomeRow, item: Any) {
        infoJob?.cancel()
        infoJob = lifecycleScope.launch {
            delay(INFO_DELAY_MS)
            val info = infoOf(row, item)
            hero.show(info)
            val url = animeUrl(item) ?: return@launch
            if (synopses.containsKey(SiteConfig.urlKey(url))) return@launch
            delay(SYNOPSIS_DELAY_MS)
            if (fetchSynopsis(url)) hero.show(infoOf(row, item))
        }
    }

    private fun animeUrl(item: Any): String? = when (item) {
        is Anime -> if (item.isEpisode) SiteConfig.animeUrlOf(item.url) else item.url
        is ContinueItem -> item.progress.animeUrl
        else -> null
    }?.takeIf { it.isNotBlank() }

    private suspend fun fetchSynopsis(url: String): Boolean {
        val key = SiteConfig.urlKey(url)
        if (synopses[key] != null) return true
        if (!parked) return false
        synopses[key] = scraper.fetchSynopsis(url) ?: return false
        return true
    }

    private fun infoOf(row: HomeRow, item: Any): HeroInfo = when (item) {
        is Anime -> {
            val episode = if (item.isEpisode) item.subtitle else null
            animeInfo(item, listOfNotNull(row.title, episode).joinToString("  ·  "))
        }
        is ContinueItem -> {
            val p = item.progress
            animeInfo(Anime(p.animeTitle, p.animeUrl.ifBlank { p.episodeUrl }, p.animeImage), "${row.title}  ·  ${item.subtitle}")
        }
        is MenuCard -> HeroInfo("menu:${item.label}", row.title, item.label, synopsis = getString(R.string.genre_hint))
        else -> HeroInfo("", row.title, "")
    }

    private fun animeInfo(anime: Anime, eyebrow: String): HeroInfo {
        val url = animeUrl(anime) ?: anime.url
        val known = Catalog.find(url) ?: anime
        val extra = synopses[SiteConfig.urlKey(url)]
        val genres = known.genres.ifEmpty { extra?.second.orEmpty() }
        return HeroInfo(
            key = SiteConfig.urlKey(url),
            eyebrow = eyebrow,
            title = SiteConfig.animeTitleOf(anime.title),
            image = anime.image,
            rating = known.rating,
            meta = listOf(known.year, known.status, genres.take(3).joinToString(", ")),
            synopsis = extra?.first.orEmpty()
        )
    }

    // ------------------------------------------------------------- Destacado

    private fun setupHero() {
        hero.playButton.setOnClickListener {
            featuredNow()?.let { startActivity(DetailsActivity.intent(this, it, autoplay = true)) }
        }
        hero.detailsButton.setOnClickListener { featuredNow()?.let { Nav.open(this, it) } }
        hero.listButton.setOnClickListener {
            val anime = featuredNow() ?: return@setOnClickListener
            toast(if (Store.toggleFavorite(anime)) R.string.fav_added else R.string.fav_removed)
            refreshHeroButtons()
            renderRows()
        }
    }

    private fun featuredNow(): Anime? = featured.getOrNull(featuredIndex)

    /** Elige los destacados del día, dando prioridad a los que tienen imagen panorámica. */
    private fun pickFeatured() {
        val candidates = feed().heroCandidates().take(HERO_CANDIDATES)
        if (candidates.isEmpty()) return
        if (featured.isEmpty()) {
            featured = candidates.take(HERO_COUNT)
            showFeatured(0)
        }
        lifecycleScope.launch {
            val good = coroutineScope {
                candidates.map { async(Dispatchers.IO) { it.takeIf { hasBanner(it) } } }.mapNotNull { it.await() }
            }
            val chosen = (good + candidates).distinctBy { it.url }.take(HERO_COUNT)
            if (chosen.map { it.url } == featured.map { it.url }) return@launch
            featured = chosen
            showFeatured(0)
            startRotation()
        }
    }

    private fun hasBanner(anime: Anime): Boolean {
        val url = SiteConfig.bannerOf(anime.image)
        if (url.isBlank()) return false
        return runCatching {
            val file = Glide.with(applicationContext).downloadOnly().load(imageModel(url)).submit().get()
            val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, size)
            size.outWidth >= MIN_BANNER_WIDTH
        }.getOrDefault(false)
    }

    private fun showFeatured(index: Int) {
        if (featured.isEmpty()) return
        featuredIndex = Math.floorMod(index, featured.size)
        hero.setDots(featured.size, featuredIndex)
        refreshHeroButtons()
        if (zone == Zone.ROWS) return // arriba se está viendo la tarjeta enfocada
        val anime = featured[featuredIndex]
        hero.show(animeInfo(anime, getString(R.string.hero_eyebrow)))
        infoJob?.cancel()
        infoJob = lifecycleScope.launch {
            if (fetchSynopsis(anime.url) && zone != Zone.ROWS && featuredNow() == anime) {
                hero.show(animeInfo(anime, getString(R.string.hero_eyebrow)))
            }
        }
    }

    private fun refreshHeroButtons() {
        val anime = featuredNow() ?: return
        hero.playButton.setText(if (Store.lastForAnime(anime.url) == null) R.string.hero_play else R.string.action_continue)
        hero.listButton.setText(if (Store.isFavorite(anime.url)) R.string.hero_in_list else R.string.hero_add_list)
    }

    /** Pasa solo al siguiente destacado mientras no se está navegando por las filas. */
    private fun startRotation() {
        rotateJob?.cancel()
        rotateJob = lifecycleScope.launch {
            while (true) {
                delay(HERO_ROTATE_MS)
                if (zone == Zone.HERO && !isStatusVisible) showFeatured(featuredIndex + 1)
            }
        }
    }

    // ------------------------------------------------------------- Foco

    private fun setupFocus() {
        root.onFocusSearchListener = BrowseFrameLayout.OnFocusSearchListener { focused, direction ->
            if (focused == null) null else nextFocus(focused, direction)
        }
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, new ->
            val target = when {
                new == null -> return@addOnGlobalFocusChangeListener
                new.isInside(railView) -> Zone.RAIL
                new.isInside(rowsView) -> Zone.ROWS
                new.isInside(heroActions) -> Zone.HERO
                else -> return@addOnGlobalFocusChangeListener
            }
            setZone(target)
        }
    }

    private fun nextFocus(focused: View, direction: Int): View? = when {
        focused.isInside(railView) -> when (direction) {
            View.FOCUS_RIGHT -> contentTarget()
            View.FOCUS_LEFT -> focused
            else -> null // ▲ ▼ dentro del menú
        }
        focused.isInside(heroActions) -> when (direction) {
            View.FOCUS_DOWN -> if (rowsAdapter.itemCount > 0) rowsView else focused
            View.FOCUS_UP -> focused
            View.FOCUS_LEFT -> if (focused === hero.playButton) rail.entry() else null
            View.FOCUS_RIGHT -> if (focused === hero.listButton) focused else null
            else -> null
        }
        focused.isInside(rowsView) -> when (direction) {
            View.FOCUS_UP -> hero.playButton
            View.FOCUS_LEFT -> rail.entry()
            else -> focused
        }
        else -> null
    }

    private var lastContent = Zone.HERO

    private fun contentTarget(): View = if (lastContent == Zone.ROWS && rowsAdapter.itemCount > 0) rowsView else hero.playButton

    private fun focusContent() {
        contentTarget().requestFocus()
    }

    private fun focusHero() {
        rowsView.setSelectedPosition(0)
        hero.playButton.requestFocus()
    }

    private fun setZone(new: Zone) {
        if (new == zone) return
        val old = zone
        zone = new
        rail.setExpanded(new == Zone.RAIL)
        if (new == Zone.RAIL) return
        lastContent = new
        val rowsMode = new == Zone.ROWS
        hero.setExpanded(!rowsMode)
        rowsClip.animate()
            .translationY(if (rowsMode) 0f else resources.getDimension(R.dimen.home_hero_extra))
            .setDuration(280).setInterpolator(DecelerateInterpolator(1.5f)).start()
        if (!rowsMode && (old == Zone.ROWS || hero.shownKey == null)) {
            showFeatured(featuredIndex)
            startRotation()
        }
    }

    override fun restoreFocus() = focusContent()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && !isStatusVisible) {
            // Sin foco (por ejemplo, al abrir): la primera flecha lo lleva al contenido.
            if (currentFocus == null && event.keyCode in DPAD) {
                focusContent()
                return true
            }
            if (zone == Zone.HERO && event.repeatCount == 0) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && hero.listButton.isFocused) {
                    showFeatured(featuredIndex + 1)
                    startRotation()
                    return true
                }
            }
            if (event.keyCode == KeyEvent.KEYCODE_SEARCH) {
                startActivity(Intent(this, SearchActivity::class.java))
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun View.isInside(group: View): Boolean {
        var v: Any? = this
        while (v is View) {
            if (v === group) return true
            v = v.parent
        }
        return false
    }

    companion object {
        private const val LISTS_MAX_AGE_MS = 8 * 60 * 60 * 1000L
        private const val INFO_DELAY_MS = 160L
        private const val SYNOPSIS_DELAY_MS = 450L
        private const val HERO_COUNT = 6
        private const val HERO_CANDIDATES = 14
        private const val HERO_ROTATE_MS = 10_000L
        private const val MIN_BANNER_WIDTH = 1000
        private val DPAD = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER
        )
    }
}
