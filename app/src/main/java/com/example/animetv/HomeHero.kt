package com.example.animetv

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.request.transition.Transition

/** Lo que se muestra arriba: el anime destacado o el que está enfocado en las filas. */
data class HeroInfo(
    val key: String,
    val eyebrow: String,
    val title: String,
    val image: String = "",
    val rating: String = "",
    val meta: List<String> = emptyList(),
    val synopsis: String = ""
)

/**
 * Parte superior de Inicio. Tiene dos tamaños:
 *  - grande: el destacado, con botones y puntos;
 *  - compacto: la información de la tarjeta enfocada, mientras se recorren las filas.
 *
 * Si el anime tiene imagen panorámica, ocupa todo el ancho; si no, su portada se ve
 * nítida a la derecha sobre ella misma difuminada.
 */
class HomeHero(private val activity: MainActivity) {

    private val images: List<ImageView> = listOf(activity.findViewById(R.id.hero_image_a), activity.findViewById(R.id.hero_image_b))
    private val poster: ImageView = activity.findViewById(R.id.hero_poster)
    private val info: View = activity.findViewById(R.id.hero_info)
    private val eyebrow: TextView = activity.findViewById(R.id.hero_eyebrow)
    private val title: TextView = activity.findViewById(R.id.hero_title)
    private val meta: TextView = activity.findViewById(R.id.hero_meta)
    private val synopsis: TextView = activity.findViewById(R.id.hero_synopsis)
    private val actions: View = activity.findViewById(R.id.hero_actions)
    private val dots: LinearLayout = activity.findViewById(R.id.hero_dots)

    val playButton: TextView = activity.findViewById(R.id.hero_play)
    val detailsButton: View = activity.findViewById(R.id.hero_details)
    val listButton: TextView = activity.findViewById(R.id.hero_list)

    private val targets = arrayOfNulls<Target<Bitmap>>(2)
    private var front = 0
    private var shownImage: String? = null
    private var shown: HeroInfo? = null
    private val withoutBanner = HashSet<String>()

    val shownKey: String? get() = shown?.key

    fun show(new: HeroInfo, animate: Boolean = true) {
        val old = shown
        if (old == new) return
        shown = new
        if (old?.key == new.key && old.title == new.title || !animate) {
            bind(new) // solo llegó la sinopsis u otro detalle
        } else {
            info.animate().cancel()
            info.animate().alpha(0f).setDuration(110).withEndAction {
                shown?.let { bind(it) }
                info.animate().alpha(1f).setDuration(240).start()
            }.start()
        }
        if (new.image.isNotBlank()) showImage(new.image)
    }

    private fun bind(i: HeroInfo) {
        info.alpha = if (info.alpha == 0f) 0f else 1f
        eyebrow.text = i.eyebrow
        title.text = i.title
        val line = SpannableStringBuilder()
        if (i.rating.isNotBlank()) {
            line.append("★ ${i.rating}")
            line.setSpan(
                ForegroundColorSpan(ContextCompat.getColor(activity, R.color.star)), 0, line.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        i.meta.filter { it.isNotBlank() }.forEach {
            if (line.isNotEmpty()) line.append("   ·   ")
            line.append(it)
        }
        meta.text = line
        meta.isVisible = line.isNotEmpty()
        synopsis.text = i.synopsis
    }

    /** Cambia entre el destacado con botones y la vista compacta. */
    fun setExpanded(expanded: Boolean) {
        title.maxLines = if (expanded) 2 else 1
        synopsis.maxLines = if (expanded) 3 else 2
        listOf(actions, dots).forEach { v ->
            v.animate().cancel()
            if (expanded) v.isVisible = true
            v.animate().alpha(if (expanded) 1f else 0f).setDuration(200)
                .withEndAction { if (!expanded) v.visibility = View.INVISIBLE }.start()
        }
    }

    fun setDots(count: Int, selected: Int) {
        if (dots.childCount != count) {
            dots.removeAllViews()
            val h = activity.resources.getDimensionPixelSize(R.dimen.hero_dot)
            repeat(count) {
                val dot = View(activity)
                dot.setBackgroundResource(R.drawable.bg_dot)
                dots.addView(dot, LinearLayout.LayoutParams(h, h).apply { marginEnd = h })
            }
        }
        val h = activity.resources.getDimensionPixelSize(R.dimen.hero_dot)
        for (i in 0 until count) {
            val dot = dots.getChildAt(i)
            dot.isSelected = i == selected
            dot.layoutParams = (dot.layoutParams as ViewGroup.MarginLayoutParams).apply { width = if (i == selected) h * 4 else h }
        }
    }

    // ------------------------------------------------------------- Imágenes

    private fun showImage(cover: String) {
        if (cover == shownImage) return
        shownImage = cover
        val banner = SiteConfig.bannerOf(cover)
        if (banner.isBlank() || banner in withoutBanner) showCover(cover) else load(banner, cover)
    }

    private fun load(url: String, cover: String, isBanner: Boolean = true) {
        val slot = 1 - front
        targets[slot]?.let { Glide.with(activity).clear(it) }
        images[slot].setImageDrawable(null)
        val target = object : CustomTarget<Bitmap>(images[slot].width.coerceAtLeast(1), images[slot].height.coerceAtLeast(1)) {
            override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                if (cover != shownImage) return
                images[slot].setImageBitmap(resource)
                swap(slot, withPoster = !isBanner)
            }

            override fun onLoadFailed(errorDrawable: Drawable?) {
                if (isBanner) {
                    withoutBanner.add(url)
                    // Glide no permite iniciar otra carga dentro de este aviso: se hace justo después.
                    images[slot].post { if (cover == shownImage && !activity.isDestroyed) showCover(cover) }
                }
            }

            override fun onLoadCleared(placeholder: Drawable?) = images[slot].setImageDrawable(null)
        }
        targets[slot] = target
        val request = Glide.with(activity).asBitmap().load(imageModel(url))
        (if (isBanner) request.centerCrop() else request.transform(CenterCrop(), SoftBlur(24))).into(target)
    }

    private fun showCover(cover: String) {
        Glide.with(activity).load(imageModel(cover)).centerCrop().into(poster)
        load(cover, cover, isBanner = false)
    }

    private fun swap(slot: Int, withPoster: Boolean) {
        front = slot
        images[slot].animate().alpha(1f).setDuration(FADE_MS).start()
        images[1 - slot].animate().alpha(0f).setDuration(FADE_MS).start()
        poster.animate().alpha(if (withPoster) 1f else 0f).setDuration(FADE_MS).start()
    }

    companion object {
        private const val FADE_MS = 450L
    }
}
