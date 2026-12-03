package com.niagara.clone

import android.graphics.Outline
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** App list with circular icons, pin (★) marker and adjustable sizes. */
class AppAdapter(
    private val onClick: (AppInfo) -> Unit,
    private val onLongClick: (AppInfo) -> Unit
) : RecyclerView.Adapter<AppAdapter.VH>() {

    private var items: List<AppInfo> = emptyList()
    private var favorites: Set<String> = emptySet()
    private var showStars: Boolean = false
    private var iconSizeDp: Int = 44
    private var textSizeSp: Float = 17f

    fun submit(newItems: List<AppInfo>, favorites: Set<String>, showStars: Boolean) {
        this.items = newItems
        this.favorites = favorites
        this.showStars = showStars
        notifyDataSetChanged()
    }

    fun setSizes(iconDp: Int, textSp: Float) {
        this.iconSizeDp = iconDp
        this.textSizeSp = textSp
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.icon)
        val name: TextView = v.findViewById(R.id.name)
        val star: TextView = v.findViewById(R.id.star)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        val vh = VH(v)
        vh.icon.clipToOutline = true
        vh.icon.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        return vh
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val density = holder.itemView.resources.displayMetrics.density
        val px = (iconSizeDp * density).toInt()
        val lp = holder.icon.layoutParams
        lp.width = px
        lp.height = px
        holder.icon.layoutParams = lp

        holder.icon.setImageDrawable(item.icon)
        holder.name.text = item.label
        holder.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        holder.star.visibility =
            if (showStars && favorites.contains(item.pkg)) View.VISIBLE else View.GONE
        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.setOnLongClickListener {
            onLongClick(item)
            true
        }
    }

    override fun getItemCount(): Int = items.size
}
