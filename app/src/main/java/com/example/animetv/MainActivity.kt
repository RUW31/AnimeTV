package com.example.animetv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.leanback.app.BrowseSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.Presenter
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Inicio: Continuar viendo, Favoritos, Explorar (Biblioteca/Buscar), secciones del sitio y Géneros. */
class MainActivity : ScraperHostActivity(R.layout.activity_main) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, MainFragment())
                .commit()
        }
    }
}

class MainFragment : BrowseSupportFragment() {

    private val rowsAdapter = ArrayObjectAdapter(ListRowPresenter())
    private val rows = HashMap<String, ListRow>()
    private var nextRowId = 0L
    private var home: Home? = null
    private var loading = false
    private var update: AppUpdate? = null
    private val scraperHost get() = requireActivity() as MainActivity

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = requireContext()
        title = getString(R.string.app_name)
        headersState = BrowseSupportFragment.HEADERS_ENABLED
        isHeadersTransitionOnBackEnabled = true
        brandColor = ContextCompat.getColor(ctx, R.color.header_bg)
        searchAffordanceColor = ContextCompat.getColor(ctx, R.color.brand)
        adapter = rowsAdapter

        setOnSearchClickedListener {
            startActivity(Intent(requireContext(), SearchActivity::class.java))
        }
        onItemViewClickedListener = OnItemViewClickedListener { _, item, _, _ ->
            when ((item as? MenuCard)?.kind) {
                MenuCard.Kind.REFRESH -> loadHome(manual = true)
                MenuCard.Kind.UPDATE -> update?.let { Updater.start(requireActivity(), it) }
                else -> Nav.open(requireActivity(), item)
            }
        }
        onItemViewSelectedListener = OnItemViewSelectedListener { _, item, _, _ ->
            (item as? CardItem)?.let { scraperHost.setBackdrop(it.image) }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (home == null) {
            // Muestra al instante la última portada guardada mientras se lee la nueva.
            home = Store.cachedHome()?.also { show(it) }
            loadHome()
            checkUpdate()
        }
    }

    private fun checkUpdate() {
        viewLifecycleOwner.lifecycleScope.launch {
            val found = Updater.check() ?: return@launch
            update = found
            render()
            if (Store.updateAsked < found.build && isResumed) {
                Updater.ask(requireActivity(), found) { Updater.start(requireActivity(), found) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Updater.resume(requireActivity())
        // Al volver del reproductor o de una ficha, actualiza progreso y favoritos.
        if (home != null) render()
    }

    private fun loadHome(manual: Boolean = false) {
        if (loading) return
        loading = true
        val host = scraperHost
        if (home == null) host.showStatus(getString(R.string.loading_catalog))
        else if (manual) toast(R.string.refreshing)
        viewLifecycleOwner.lifecycleScope.launch {
            val fresh = host.scraper.scrapeHome()
            host.scraper.stop()
            loading = false
            when {
                fresh.catalog.isNotEmpty() -> {
                    Store.saveHome(fresh)
                    home = fresh
                    host.hideStatus()
                    show(fresh)
                    if (manual) toast(R.string.refreshed)
                }
                home != null -> toast(R.string.offline_catalog)
                else -> host.showError(getString(R.string.no_results)) { loadHome() }
            }
        }
    }

    private fun toast(text: Int) = Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()

    private fun show(h: Home) {
        Catalog.remember(h.catalog)
        render()
        h.catalog.firstOrNull()?.let { scraperHost.setBackdrop(it.image) }
    }

    /** Calcula qué filas tocan y aplica solo las diferencias, para no perder el foco. */
    private fun render() {
        val h = home ?: return
        val map = h.siteMap
        val cards = { CardPresenter { item -> Nav.showMenu(requireActivity(), item) { render() } } }
        val menus = { MenuPresenter() }

        val list = ArrayList<ListRow?>()
        list.add(row("continue", getString(R.string.row_continue), Store.continueWatching().map { ContinueItem(it) }, cards))
        list.add(row("favorites", getString(R.string.row_favorites), Store.favorites(), cards))
        list.add(row("explore", getString(R.string.row_explore), exploreCards(map), menus))

        // Primero los episodios nuevos y después el resto, en el orden del sitio.
        val (withEpisodes, others) = h.catalog.groupBy { it.section }.toList()
            .partition { (_, items) -> items.count { it.isEpisode } * 2 > items.size }
        (withEpisodes + others).forEach { (section, items) ->
            list.add(row("site:$section", section, items, cards))
        }
        val genres = map.genres.map { MenuCard(MenuCard.Kind.GENRE, it.name, R.drawable.ic_genre, it.url) }
        list.add(row("genres", getString(R.string.row_genres), genres, menus))

        rowsAdapter.setItems(list.filterNotNull(), CardDiff)
    }

    private fun exploreCards(map: SiteMap): List<MenuCard> = buildList {
        if (update != null) add(MenuCard(MenuCard.Kind.UPDATE, getString(R.string.menu_update), R.drawable.ic_update))
        add(MenuCard(MenuCard.Kind.LIBRARY, getString(R.string.menu_library), R.drawable.ic_library, map.libraryUrl))
        add(MenuCard(MenuCard.Kind.SEARCH, getString(R.string.menu_search), R.drawable.ic_search))
        map.categories.forEach { add(MenuCard(MenuCard.Kind.LIBRARY, it.name, R.drawable.ic_library, it.url)) }
        add(MenuCard(MenuCard.Kind.HISTORY, getString(R.string.menu_history), R.drawable.ic_history))
        add(MenuCard(MenuCard.Kind.RANDOM, getString(R.string.menu_random), R.drawable.ic_random))
        add(MenuCard(MenuCard.Kind.REFRESH, getString(R.string.menu_refresh), R.drawable.ic_reload))
    }

    /** Reutiliza la fila si ya existía. Devuelve null si no hay nada que mostrar. */
    private fun row(key: String, name: String, items: List<Any>, presenter: () -> Presenter): ListRow? {
        if (items.isEmpty()) return null
        val row = rows.getOrPut(key) { ListRow(HeaderItem(nextRowId++, name), ArrayObjectAdapter(presenter())) }
        val adapter = row.adapter as ArrayObjectAdapter
        if (adapter.unmodifiableList<Any>() != items) adapter.setItems(items, CardDiff)
        return row
    }
}
