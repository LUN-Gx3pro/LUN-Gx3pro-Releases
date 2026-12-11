package app.x3pro.video

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import app.x3pro.i18n.AppFonts
import java.net.HttpURLConnection
import java.net.URL

/** One list entry: a section header, or a tappable row. */
internal data class Row(
    val title: String,
    val subtitle: String?,
    val icon: String,
    val header: Boolean = false,
    val onTap: (() -> Unit)? = null,
)

/** RecyclerView adapter for car-screen lists: headers and icon+title rows. */
internal class RowAdapter(
    private val icons: IconLoader,
    private val dp: (Int) -> Int,
) : RecyclerView.Adapter<RowAdapter.VH>() {

    private var rows: List<Row> = emptyList()

    @SuppressLint("NotifyDataSetChanged")
    fun submit(newRows: List<Row>) { rows = newRows; notifyDataSetChanged() }

    override fun getItemViewType(position: Int) = if (rows[position].header) 1 else 0
    override fun getItemCount() = rows.size

    class VH(val root: View, val logo: ImageView?, val title: TextView, val subtitle: TextView?) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        if (viewType == 1) {
            val tv = TextView(ctx).apply {
                setTextColor(Color.parseColor("#9AA7AE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(16), dp(14), dp(16), dp(6))
                typeface = AppFonts.bold(ctx)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            return VH(tv, null, tv, null)
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            background = GradientDrawable().apply { setColor(Color.parseColor("#12181D")) }
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(2) }
        }
        val logo = ImageView(ctx).apply {
            setBackgroundColor(Color.parseColor("#1F2A30"))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        row.addView(logo, LinearLayout.LayoutParams(dp(64), dp(40)).apply { marginEnd = dp(16) })
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        // VIEW_START: Latin channel names still line up with the row's start edge in Arabic.
        val title = TextView(ctx).apply {
            setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = AppFonts.regular(ctx); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        val subtitle = TextView(ctx).apply {
            setTextColor(Color.parseColor("#9AA7AE")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = AppFonts.regular(ctx); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        texts.addView(title); texts.addView(subtitle)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return VH(row, logo, title, subtitle)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val r = rows[position]
        holder.title.text = r.title
        holder.subtitle?.let {
            if (r.subtitle.isNullOrBlank()) { it.visibility = View.GONE } else { it.visibility = View.VISIBLE; it.text = r.subtitle }
        }
        holder.logo?.let { icons.load(r.icon, it) }
        holder.root.setOnClickListener(if (r.onTap != null) View.OnClickListener { r.onTap.invoke() } else null)
    }
}

/** Tiny async logo loader: one background thread per image, in-memory LRU, no extra deps. */
internal class IconLoader {
    private val cache = LruCache<String, Bitmap>(200)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var alive = true

    fun load(url: String, target: ImageView) {
        target.setImageBitmap(null)
        if (url.isBlank()) return
        cache.get(url)?.let { target.setImageBitmap(it); return }
        target.tag = url
        Thread {
            if (!alive) return@Thread
            val bmp = runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            }.getOrNull() ?: return@Thread
            cache.put(url, bmp)
            main.post { if (alive && target.tag == url) target.setImageBitmap(bmp) }
        }.start()
    }

    fun shutdown() {
        alive = false
        cache.evictAll()
    }
}
