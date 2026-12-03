package fi.kuvatasku

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Albumien ja tunnisteiden kansiruudukko. Kierrättää kaksi kansikuvaa sisältävän rivin. */
class PhotoGroupsAdapter(private val context: Context, private val thumbnails: ThumbnailLoader,
    private val groups: List<PhotoGroup>, private val open: (PhotoGroup) -> Unit) : BaseAdapter() {
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
    override fun getCount() = (groups.size + 1) / 2
    override fun getItem(position: Int) = groups[position * 2]
    override fun getItemId(position: Int) = position.toLong()
    override fun isEnabled(position: Int) = false
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = convertView as? LinearLayout ?: LinearLayout(context).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            repeat(2) {
                val tile = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
                val cover = object : ImageView(context) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY))
                    }
                }.apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(AppColors(context).tile); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                tile.addView(cover, LinearLayout.LayoutParams(-1, -2))
                tile.addView(TextView(context).apply { textSize = 16f; setTextColor(AppColors(context).text); setPadding(0, dp(8), 0, 0); maxLines = 2 })
                tile.addView(TextView(context).apply { textSize = 13f; setTextColor(AppColors(context).secondary) })
                addView(tile, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        repeat(2) { slot ->
            val tile = row.getChildAt(slot) as LinearLayout
            val image = tile.getChildAt(0) as ImageView
            val group = groups.getOrNull(position * 2 + slot)
            thumbnails.unbind(image)
            tile.visibility = if (group == null) View.INVISIBLE else View.VISIBLE
            tile.setOnClickListener(null)
            if (group != null) {
                (tile.getChildAt(1) as TextView).text = group.title
                (tile.getChildAt(2) as TextView).text = context.getString(R.string.kuvaa, (group.photos.size).toString())
                tile.contentDescription = context.getString(R.string.kuvaa_2, group.title, (group.photos.size).toString()); tile.isFocusable = true
                tile.setOnClickListener { open(group) }
                val cover = group.photos.firstOrNull()
                if (cover == null) image.setImageResource(R.drawable.ic_tag)
                else thumbnails.bind(image, cover.uri) { success -> if (!success) image.setImageResource(R.drawable.ic_tag) }
            }
        }
        return row
    }
}
