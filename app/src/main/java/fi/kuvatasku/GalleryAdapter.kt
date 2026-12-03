package fi.kuvatasku

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Päiväotsikko ja kolmen kuvan rivi kierrätetään erillisinä näkymätyyppeinä.
 * Näkyvien ruutujen lisäksi ei luoda ImageView-olioita koko puhelimen kirjastolle.
 */
class GalleryAdapter(private val context: Context, private val thumbnails: ThumbnailLoader, private val open: (GalleryPhoto) -> Unit, private val longPress: (GalleryPhoto) -> Unit) : BaseAdapter() {
    private data class Row(val title: String? = null, val photos: List<GalleryPhoto> = emptyList())
    private var rows = emptyList<Row>()
    private var selection = emptySet<String>()
    private var columns = 3
    private val colors = AppColors(context)
    private val dp get() = context.resources.displayMetrics.density
    private fun px(value: Int) = (dp * value).toInt()

    fun setSelection(uris: Set<String>) { selection = uris.toSet(); notifyDataSetChanged() }

    fun submit(photos: List<GalleryPhoto>, columns: Int) {
        this.columns = columns.coerceIn(1, 10)
        rows = photos.groupBy { it.day }.flatMap { (day, group) ->
            val today = LocalDate.now()
            val title = when (day) {
                null -> context.getString(R.string.tallennetut_kuvat)
                today -> context.getString(R.string.tanaan)
                today.minusDays(1) -> context.getString(R.string.eilen)
                else -> day.format(DateTimeFormatter.ofPattern("d. MMMM yyyy", Locale.forLanguageTag("fi-FI")))
            }
            listOf(Row(title)) + group.chunked(this.columns).map { Row(photos = it) }
        }
        notifyDataSetChanged()
    }
    override fun getCount() = rows.size
    override fun getItem(position: Int): Any = rows[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun isEnabled(position: Int) = false
    override fun getViewTypeCount() = 2
    override fun getItemViewType(position: Int) = if (rows[position].title != null) 0 else 1

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = rows[position]
        if (row.title != null) return (convertView as? TextView ?: TextView(context).apply {
            textSize = 15f; setTextColor(colors.text); setPadding(px(16), px(20), px(16), px(12))
        }).apply { text = row.title }
        val line = convertView as? LinearLayout ?: LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        if (line.childCount != columns) {
            line.removeAllViews()
            repeat(columns) {
                val tile = object : FrameLayout(context) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) { super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY)) }
                }
                tile.addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(colors.tile); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(-1, -1))
                tile.addView(TextView(context).apply { text = context.getString(R.string.media_ei_saatavilla); textSize = 12f; gravity = Gravity.CENTER; setTextColor(colors.secondary); setPadding(px(8), 0, px(8), 0); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(-1, -1))
                tile.addView(TextView(context).apply { text = "●"; textSize = 12f; setTextColor(Color.WHITE); setShadowLayer(3f, 0f, 1f, Color.BLACK); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(px(24), px(24), Gravity.BOTTOM or Gravity.END))
                tile.addView(TextView(context).apply { textSize = 17f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(px(28), px(28), Gravity.TOP or Gravity.END).apply { topMargin = px(8); marginEnd = px(8) })
                tile.addView(TextView(context).apply { textSize = 12f; setTextColor(Color.WHITE); setBackgroundColor(0x99000000.toInt()); setPadding(px(4), px(2), px(4), px(2)) }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
                line.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = px(2) })
            }
        }
        repeat(columns) { column ->
            val tile = line.getChildAt(column) as FrameLayout
            val photo = row.photos.getOrNull(column)
            tile.visibility = if (photo == null) View.INVISIBLE else View.VISIBLE
            val image = tile.getChildAt(0) as ImageView
            val error = tile.getChildAt(1)
            image.tag = null
            if (photo != null) {
                (tile.getChildAt(4) as TextView).apply { text = context.getString(R.string.video_duration_label, photo.durationLabel); visibility = if (photo.isVideo) View.VISIBLE else View.GONE }
                tile.contentDescription = "${photo.name}${photo.entry?.tags?.takeIf { it.isNotEmpty() }?.joinToString(", ", ", tunnisteet ") ?: ""}"
                tile.isFocusable = true
                tile.setOnClickListener { open(photo) }
                tile.setOnLongClickListener { longPress(photo); true }
                val chosen = photo.storageUri in selection
                tile.isSelected = chosen
                tile.stateDescription = if (selection.isEmpty()) null else if (chosen) context.getString(R.string.valittu) else context.getString(R.string.ei_valittu)
                tile.foreground = GradientDrawable().apply { setColor(if (chosen) 0x331A73E8 else Color.TRANSPARENT); if (chosen) setStroke(px(2), Color.rgb(26, 115, 232)) }
                (tile.getChildAt(3) as TextView).apply {
                    visibility = if (selection.isEmpty()) View.GONE else View.VISIBLE
                    text = if (chosen) "✓" else ""
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (chosen) Color.rgb(26, 115, 232) else 0x66000000); setStroke(px(2), Color.WHITE) }
                }
                (tile.getChildAt(2) as TextView).visibility = if (photo.entry?.tags?.isNotEmpty() == true) View.VISIBLE else View.GONE
                error.visibility = View.GONE
                thumbnails.bind(image, photo.uri) { success -> error.visibility = if (success) View.GONE else View.VISIBLE }
            }
        }
        return line
    }
}
