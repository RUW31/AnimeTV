package com.example.animetv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

/** Filas horizontales de Inicio. Cada una recuerda en qué tarjeta estabas. */
class HomeRowsAdapter(
    private val onFocused: (HomeRow, Any) -> Unit,
    private val onClick: (Any) -> Unit,
    private val onLongClick: (Any) -> Unit
) : ListAdapter<HomeRow, HomeRowsAdapter.RowHolder>(RowDiff) {

    private val positions = HashMap<String, Int>()

    inner class RowHolder(view: View, style: RowStyle) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.row_title)
        private val grid: HorizontalGridView = view.findViewById(R.id.row_grid)
        private val items = ArrayObjectAdapter(HomeCardPresenter(style, { item -> row?.let { onFocused(it, item) } }, onLongClick))
        private var row: HomeRow? = null

        init {
            val res = view.resources
            grid.layoutParams.height = res.getDimensionPixelSize(
                when (style) {
                    RowStyle.POSTER -> R.dimen.home_row_poster
                    RowStyle.WIDE -> R.dimen.home_row_wide
                    RowStyle.TILE -> R.dimen.home_row_tile
                }
            )
            grid.itemAnimator = null
            grid.setHorizontalSpacing(res.getDimensionPixelSize(R.dimen.home_card_spacing))
            // La tarjeta enfocada se queda siempre a la izquierda y la fila se desliza debajo.
            grid.windowAlignment = BaseGridView.WINDOW_ALIGN_HIGH_EDGE
            grid.windowAlignmentOffset = res.getDimensionPixelSize(R.dimen.home_content_start)
            grid.windowAlignmentOffsetPercent = BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED
            grid.itemAlignmentOffsetPercent = 0f
            grid.setFocusOutAllowed(true, false)
            grid.adapter = ItemBridgeAdapter(items).apply {
                setAdapterListener(object : ItemBridgeAdapter.AdapterListener() {
                    override fun onCreate(viewHolder: ItemBridgeAdapter.ViewHolder) {
                        viewHolder.itemView.setOnClickListener { viewHolder.item?.let(onClick) }
                    }
                })
            }
        }

        fun bind(new: HomeRow) {
            title.text = new.title
            val same = row?.key == new.key
            row = new
            if (same) {
                items.setItems(new.items, CardDiff)
            } else {
                items.setItems(new.items, null)
                grid.setSelectedPosition((positions[new.key] ?: 0).coerceIn(0, new.items.lastIndex))
            }
        }

        fun remember() {
            row?.let { positions[it.key] = grid.selectedPosition.coerceAtLeast(0) }
        }
    }

    override fun getItemViewType(position: Int): Int = getItem(position).style.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowHolder =
        RowHolder(LayoutInflater.from(parent.context).inflate(R.layout.home_row, parent, false), RowStyle.entries[viewType])

    override fun onBindViewHolder(holder: RowHolder, position: Int) = holder.bind(getItem(position))

    override fun onViewRecycled(holder: RowHolder) = holder.remember()

    private object RowDiff : DiffUtil.ItemCallback<HomeRow>() {
        override fun areItemsTheSame(oldItem: HomeRow, newItem: HomeRow) = oldItem.key == newItem.key
        override fun areContentsTheSame(oldItem: HomeRow, newItem: HomeRow) = oldItem == newItem
        override fun getChangePayload(oldItem: HomeRow, newItem: HomeRow): Any = Unit // reutiliza la misma vista: no se pierde el foco
    }
}
