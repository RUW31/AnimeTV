package com.example.animetv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.leanback.app.VerticalGridSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.VerticalGridPresenter
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Biblioteca del sitio, un género o el historial en cuadrícula, cargando más páginas al bajar. */
class LibraryActivity : ScraperHostActivity(R.layout.activity_main) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, LibraryFragment())
                .commit()
        }
    }

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_URL = "extra_url"

        /** "URL" interna: muestra el historial guardado en la TV en vez de una página del sitio. */
        const val URL_HISTORY = "animetv:history"
        const val URL_FAVORITES = "animetv:favorites"

        fun intent(context: Context, title: String, url: String): Intent =
            Intent(context, LibraryActivity::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_URL, url)
    }
}

class LibraryFragment : VerticalGridSupportFragment() {

    private val gridAdapter = ArrayObjectAdapter(CardPresenter { onLongClick(it) })
    private val seen = HashSet<String>()
    private var nextUrl: String? = null
    private var loading = false
    private var exhausted = false
    private val scraperHost get() = requireActivity() as LibraryActivity
    private val pageUrl get() = requireActivity().intent.getStringExtra(LibraryActivity.EXTRA_URL).orEmpty()
    private val baseTitle
        get() = requireActivity().intent.getStringExtra(LibraryActivity.EXTRA_TITLE) ?: getString(R.string.menu_library)
    /** Historial y Mi lista salen de la TV, no del sitio. */
    private val isLocal get() = pageUrl == LibraryActivity.URL_HISTORY || pageUrl == LibraryActivity.URL_FAVORITES

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = baseTitle
        gridPresenter = VerticalGridPresenter(FocusHighlight.ZOOM_FACTOR_SMALL).apply { numberOfColumns = 5 }
        adapter = gridAdapter

        onItemViewClickedListener = OnItemViewClickedListener { _, item, _, _ ->
            Nav.open(requireActivity(), item)
        }
        setOnItemViewSelectedListener(OnItemViewSelectedListener { _, item, _, _ ->
            (item as? CardItem)?.let { scraperHost.setBackdrop(it.image) }
            // Al llegar a las dos últimas filas, pide la siguiente página.
            if (item != null && gridAdapter.indexOf(item) >= gridAdapter.size() - 12) loadMore()
        })
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (!isLocal && gridAdapter.size() == 0) loadFirst()
    }

    override fun onResume() {
        super.onResume()
        if (isLocal) showLocal()
    }

    private fun showLocal() {
        exhausted = true
        val history = pageUrl == LibraryActivity.URL_HISTORY
        val items: List<Any> = if (history) Store.history().map { ContinueItem(it) } else Store.favorites()
        gridAdapter.setItems(items, CardDiff)
        updateTitle()
        if (items.isEmpty()) scraperHost.showStatus(getString(if (history) R.string.history_empty else R.string.favorites_empty), spinner = false)
        else scraperHost.hideStatus()
    }

    private fun onLongClick(item: Any) =
        Nav.showMenu(requireActivity(), item) { if (isLocal) showLocal() }

    private fun updateTitle() {
        title = if (gridAdapter.size() == 0) baseTitle else getString(R.string.title_count, baseTitle, gridAdapter.size())
    }

    private fun loadFirst() {
        val host = scraperHost
        val url = pageUrl
        if (url.isBlank()) return
        loading = true
        host.showStatus(getString(R.string.loading_library))
        viewLifecycleOwner.lifecycleScope.launch {
            val page = host.scraper.scrapeListPage(url)
            loading = false
            if (!append(page)) {
                host.showError(getString(R.string.library_empty)) { loadFirst() }
            } else {
                host.hideStatus()
            }
        }
    }

    private fun loadMore() {
        if (loading || exhausted) return
        loading = true
        val host = scraperHost
        viewLifecycleOwner.lifecycleScope.launch {
            val next = nextUrl
            val page = if (next != null) host.scraper.scrapeListPage(next, timeoutMs = 12_000)
            else host.scraper.loadMoreInPlace()
            loading = false
            if (!append(page)) exhausted = true
        }
    }

    /** Agrega solo los animes nuevos. Devuelve false si no llegó nada nuevo. */
    private fun append(page: ListPage): Boolean {
        nextUrl = page.nextUrl
        val fresh = page.items.filter { seen.add(it.url) }
        if (fresh.isEmpty()) return false
        gridAdapter.addAll(gridAdapter.size(), fresh)
        Catalog.remember(fresh)
        updateTitle()
        return true
    }
}
