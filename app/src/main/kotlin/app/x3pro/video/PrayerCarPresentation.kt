package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.i18n.AppLanguage
import app.x3pro.prayer.PrayerPrefs
import app.x3pro.prayer.PrayerResult

/**
 * Car-side prayer-times screen, Islamic visual style: a deep-green geometric
 * background (tiled 8-point stars + crescent), the city and Gregorian/Hijri
 * date, and the day's six times as cards with the next prayer highlighted and
 * a live countdown. Times are computed offline by [PrayerPrefs]/PrayerTimes.
 */
class PrayerCarPresentation(
    context: Context,
    display: Display,
    onExit: () -> Unit,
) : CarScreenPresentation(context, display, onExit) {
    private var content: PrayerContent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Car windows get the system language otherwise -- see AppLanguage.uiContext.
        val context = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        content = buildPrayerContent(context).also { setContentView(app.x3pro.i18n.AppLanguage.directed(it.root, context)) }
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

class PrayerContent(val root: View, private val onDestroy: () -> Unit) {
    fun destroy() = onDestroy()
}

private val GOLD = Color.parseColor("#E3C56B")
private val CREAM = Color.parseColor("#CFE6DC")

@SuppressLint("SetTextI18n")
fun buildPrayerContent(context: Context): PrayerContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val main = Handler(Looper.getMainLooper())
    val arabic = AppLanguage.isArabic(context)

    val root = FrameLayout(context)
    root.addView(PrayerBackgroundView(context), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

    if (!PrayerPrefs.isSet(context)) {
        root.addView(TextView(context).apply {
            text = context.getString(R.string.car_prayer_set_city_hint)
            gravity = Gravity.CENTER
            setTextColor(CREAM)
            typeface = AppFonts.regular(context)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return PrayerContent(root) {}
    }

    val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(20), dp(24), dp(20))
    }
    val cityView = TextView(context).apply {
        text = PrayerPrefs.city(context)?.let { "${it.name}, ${it.country}" } ?: ""
        setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f); gravity = Gravity.CENTER
        typeface = AppFonts.regular(context)
    }
    val dateView = TextView(context).apply {
        text = PrayerPrefs.dateLabel(context)
        setTextColor(CREAM); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); gravity = Gravity.CENTER
        typeface = AppFonts.regular(context)
        setPadding(0, dp(4), 0, dp(6))
    }
    val countdownView = TextView(context).apply {
        setTextColor(GOLD); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); gravity = Gravity.CENTER
        typeface = AppFonts.regular(context)
        setPadding(0, 0, 0, dp(16))
    }
    column.addView(cityView); column.addView(dateView); column.addView(countdownView)

    val cardsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    val keys = listOf("fajr", "sunrise", "dhuhr", "asr", "maghrib", "isha")
    // Second line under the Arabic name: the French/English name. Hidden in Arabic so the name shows once.
    val names = mapOf(
        "fajr" to R.string.car_prayer_fajr, "sunrise" to R.string.car_prayer_sunrise, "dhuhr" to R.string.car_prayer_dhuhr,
        "asr" to R.string.car_prayer_asr, "maghrib" to R.string.car_prayer_maghrib, "isha" to R.string.car_prayer_isha,
    ).mapValues { context.getString(it.value) }
    val ar = mapOf("fajr" to "الفجر", "sunrise" to "الشروق", "dhuhr" to "الظهر", "asr" to "العصر", "maghrib" to "المغرب", "isha" to "العشاء")

    class Card(val key: String, val card: LinearLayout, val time: TextView)
    val cards = keys.map { k ->
        val arV = TextView(context).apply { text = ar[k]; setTextColor(GOLD); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); gravity = Gravity.CENTER; typeface = AppFonts.regular(context) }
        val enV = TextView(context).apply {
            text = names[k]; setTextColor(CREAM); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); gravity = Gravity.CENTER
            typeface = AppFonts.regular(context)
            if (arabic) visibility = View.GONE
        }
        val timeV = TextView(context).apply {
            setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f); gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
            typeface = AppFonts.regular(context)
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(6), dp(16), dp(6), dp(16))
            addView(arV); addView(enV); addView(timeV)
        }
        cardsRow.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(5); marginEnd = dp(5) })
        Card(k, card, timeV)
    }
    column.addView(cardsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

    fun cardBg(highlight: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(if (highlight) Color.parseColor("#2A7A5E") else Color.parseColor("#33103A2C"))
        if (highlight) setStroke(dp(2), GOLD)
    }
    fun timeOf(r: PrayerResult, k: String) = when (k) {
        "fajr" -> r.fajr; "sunrise" -> r.sunrise; "dhuhr" -> r.dhuhr
        "asr" -> r.asr; "maghrib" -> r.maghrib; else -> r.isha
    }

    val prayerOrder = listOf("fajr", "dhuhr", "asr", "maghrib", "isha")
    fun refresh() {
        val res = PrayerPrefs.today(context) ?: return
        cards.forEach { it.time.text = timeOf(res, it.key) }
        val nowMin = PrayerPrefs.nowMinutes(context)
        var nextKey: String? = null
        var nextMin = Int.MAX_VALUE
        for (k in prayerOrder) {
            val m = res.minutes[k] ?: -1
            if (m in (nowMin + 1)..nextMin) { nextMin = m; nextKey = k }
        }
        val delta = if (nextKey == null) {
            nextKey = "fajr"; (1440 - nowMin) + (res.minutes["fajr"] ?: 0)
        } else nextMin - nowMin
        cards.forEach { it.card.background = cardBg(it.key == nextKey) }
        countdownView.text = context.getString(R.string.car_prayer_next, names[nextKey] ?: "", formatPrayerCountdown(context, delta))
    }

    val ticker = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 30_000) }
    }
    main.post(ticker)

    return PrayerContent(root) { main.removeCallbacks(ticker) }
}

/** Deep-green gradient with a faint tiled 8-point-star lattice and a crescent. */
private class PrayerBackgroundView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(28, 227, 197, 107)
    }
    private val crescent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(45, 227, 197, 107) }
    private val cut = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            Color.parseColor("#0C4332"), Color.parseColor("#05160F"), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, fill)
        val step = h / 4.2f
        val r = step * 0.42f
        var y = step * 0.2f
        while (y < h + step) {
            var x = step * 0.2f
            while (x < w + step) { drawStar(canvas, x, y, r); x += step }
            y += step
        }
        val cx = w * 0.85f; val cy = h * 0.2f; val cr = h * 0.12f
        canvas.drawCircle(cx, cy, cr, crescent)
        cut.shader = fill.shader
        canvas.drawCircle(cx + cr * 0.42f, cy - cr * 0.18f, cr * 0.92f, cut)
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, r: Float) {
        c.drawPath(square(cx, cy, r, 0.0), line)
        c.drawPath(square(cx, cy, r, Math.PI / 4), line)
    }

    private fun square(cx: Float, cy: Float, r: Float, rot: Double): Path {
        val p = Path()
        for (i in 0..3) {
            val a = rot + Math.PI / 2 * i + Math.PI / 4
            val px = cx + (r * Math.cos(a)).toFloat()
            val py = cy + (r * Math.sin(a)).toFloat()
            if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
        }
        p.close()
        return p
    }
}
