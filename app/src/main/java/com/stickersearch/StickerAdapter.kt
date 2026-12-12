package com.stickersearch

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageView

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** Square sticker thumbnails for a GridView. */
class StickerAdapter(private val ctx: Context, private val px: Int) : BaseAdapter() {
    var items: List<Sticker> = emptyList()
        set(v) { field = v; notifyDataSetChanged() }

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val iv = (convertView as? ImageView) ?: ImageView(ctx).apply {
            layoutParams = AbsListView.LayoutParams(px, px)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val p = ctx.dp(4)
            setPadding(p, p, p, p)
        }
        val s = items[position]
        iv.contentDescription = s.description.ifBlank { "Sticker without description" }
        Images.loadThumb(ctx, s, px, iv)
        return iv
    }
}
