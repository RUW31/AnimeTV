package com.example.animetv

import android.content.Context
import android.graphics.Outline
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.core.view.isVisible
import androidx.leanback.widget.Presenter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions

/**
 * Tarjeta de Inicio: imagen con esquinas redondeadas que crece y muestra un marco claro al enfocarla.
 * El marco va separado de la imagen para que se vea bien sobre cualquier portada.
 */
class HomeCardView(context: Context, @LayoutRes layout: Int) : FrameLayout(context) {

    private val ring: View
    var onFocused: (() -> Unit)? = null

    init {
        LayoutInflater.from(context).inflate(layout, this, true)
        ring = findViewById(R.id.card_ring)
        isFocusable = true
        isFocusableInTouchMode = true
        clipChildren = false
        val radius = resources.getDimension(R.dimen.home_card_radius)
        findViewById<View>(R.id.card_frame).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        val scale = if (gainFocus) FOCUS_SCALE else 1f
        animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_MS).setInterpolator(DecelerateInterpolator()).start()
        ring.animate().alpha(if (gainFocus) 1f else 0f).setDuration(FOCUS_MS).start()
        if (gainFocus) onFocused?.invoke()
    }

    companion object {
        private const val FOCUS_SCALE = 1.07f
        private const val FOCUS_MS = 170L
    }
}

/** Presenter de las tres clases de tarjeta. Avisa del foco para que el panel de arriba muestre los datos. */
class HomeCardPresenter(
    private val style: RowStyle,
    private val onFocused: (Any) -> Unit,
    private val onLongClick: (Any) -> Unit
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): Presenter.ViewHolder {
        val layout = when (style) {
            RowStyle.POSTER -> R.layout.home_card_poster
            RowStyle.WIDE -> R.layout.home_card_wide
            RowStyle.TILE -> R.layout.home_card_tile
        }
        return Presenter.ViewHolder(HomeCardView(parent.context, layout))
    }

    override fun onBindViewHolder(viewHolder: Presenter.ViewHolder, item: Any?) {
        val card = viewHolder.view as HomeCardView
        val data = item ?: return
        card.onFocused = { onFocused(data) }
        when (data) {
            is MenuCard -> bindTile(card, data)
            is ContinueItem -> bindWide(card, data)
            is Anime -> bindPoster(card, data)
        }
        if (data is CardItem) card.setOnLongClickListener {
            onLongClick(data)
            true
        }
    }

    private fun bindPoster(card: HomeCardView, anime: Anime) {
        card.contentDescription = listOfNotNull(anime.title, anime.subtitle).joinToString(", ")
        // El título solo se ve mientras no hay portada; al enfocar, aparece grande arriba.
        card.findViewById<TextView>(R.id.card_title).text = SiteConfig.animeTitleOf(anime.title)
        card.findViewById<TextView>(R.id.card_badge).apply {
            val number = if (anime.isEpisode) SiteConfig.episodeNumber(anime.url) else null
            isVisible = number != null
            text = context.getString(R.string.badge_episode, number ?: 0)
        }
        load(card, anime.image, null)
    }

    private fun bindWide(card: HomeCardView, item: ContinueItem) {
        val p = item.progress
        card.contentDescription = "${item.title}, ${item.subtitle}"
        card.findViewById<TextView>(R.id.card_title).text = item.title
        card.findViewById<TextView>(R.id.card_subtitle).text = item.subtitle
        card.findViewById<ProgressBar>(R.id.card_progress).apply {
            isVisible = p.fraction > 0.01f
            progress = (p.fraction * 100).toInt()
        }
        load(card, SiteConfig.bannerOf(p.animeImage).ifBlank { p.animeImage }, p.animeImage)
    }

    private fun bindTile(card: HomeCardView, menu: MenuCard) {
        card.contentDescription = menu.label
        card.findViewById<TextView>(R.id.card_title).text = menu.label
        // Cada género tiene su propio tono, siempre el mismo.
        val tints = card.resources.obtainTypedArray(R.array.genre_tints)
        val color = tints.getColor(Math.floorMod(menu.label.hashCode(), tints.length()), 0)
        tints.recycle()
        card.findViewById<View>(R.id.card_frame).setBackgroundColor(color)
    }

    private fun load(card: HomeCardView, url: String, fallback: String?) {
        val image = card.findViewById<ImageView>(R.id.card_image)
        if (url.isBlank()) {
            Glide.with(card).clear(image)
            return
        }
        var request = Glide.with(card).load(imageModel(url)).centerCrop()
            .transition(DrawableTransitionOptions.withCrossFade(200))
        if (!fallback.isNullOrBlank() && fallback != url) {
            request = request.error(Glide.with(card).load(imageModel(fallback)).centerCrop())
        }
        request.into(image)
    }

    override fun onUnbindViewHolder(viewHolder: Presenter.ViewHolder) {
        val card = viewHolder.view as HomeCardView
        card.onFocused = null
        card.findViewById<ImageView>(R.id.card_image)?.let { Glide.with(card).clear(it) }
    }
}
