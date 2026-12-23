package com.example.animetv

import android.animation.ValueAnimator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible

/** Menú lateral: solo íconos; al entrar con ◀ se abre y muestra los nombres. */
class HomeRail(private val rail: ViewGroup, private val scrim: View, private val onClick: (MenuCard) -> Unit) {

    private val list: LinearLayout = rail.findViewById(R.id.rail_items)
    private val brand: View = rail.findViewById(R.id.rail_brand)
    private val collapsed = rail.resources.getDimensionPixelSize(R.dimen.rail_width)
    private val open = rail.resources.getDimensionPixelSize(R.dimen.rail_width_open)
    private var animator: ValueAnimator? = null
    private var items: List<MenuCard> = emptyList()
    private var expanded = false

    fun setItems(new: List<MenuCard>) {
        if (new == items) return
        val focused = list.children().indexOfFirst { it.isFocused }
        items = new
        list.removeAllViews()
        new.forEach { menu ->
            val v = LayoutInflater.from(rail.context).inflate(R.layout.home_rail_item, list, false)
            v.findViewById<ImageView>(R.id.rail_icon).setImageResource(menu.icon)
            v.findViewById<TextView>(R.id.rail_label).apply {
                text = menu.label
                alpha = if (expanded) 1f else 0f
            }
            v.contentDescription = menu.label
            v.isSelected = menu.kind == MenuCard.Kind.HOME
            v.setOnClickListener { onClick(menu) }
            list.addView(v)
        }
        if (focused >= 0) list.getChildAt(focused.coerceAtMost(list.childCount - 1))?.requestFocus()
    }

    /** Al entrar al menú, el foco empieza en Inicio. */
    fun entry(): View? = list.children().firstOrNull { it.isSelected } ?: list.getChildAt(0)

    fun setExpanded(value: Boolean) {
        if (value == expanded) return
        expanded = value
        animator?.cancel()
        animator = ValueAnimator.ofInt(rail.layoutParams.width, if (value) open else collapsed).apply {
            duration = 200
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                rail.layoutParams.width = it.animatedValue as Int
                rail.requestLayout()
            }
            start()
        }
        val alpha = if (value) 1f else 0f
        list.children().forEach { it.findViewById<View>(R.id.rail_label).animate().alpha(alpha).setDuration(200).start() }
        brand.animate().alpha(alpha).setDuration(200).start()
        scrim.isVisible = true
        scrim.animate().alpha(alpha).setDuration(200).start()
    }

    private fun ViewGroup.children(): List<View> = (0 until childCount).map { getChildAt(it) }
}
