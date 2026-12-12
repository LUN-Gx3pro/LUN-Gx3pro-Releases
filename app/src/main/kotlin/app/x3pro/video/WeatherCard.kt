package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.x3pro.i18n.AppFonts
import app.x3pro.settings.AppSettings

/**
 * Compact car home screen weather widget: transparent background with
 * theme-matched accent border, a small drawn thermometer icon, and the
 * current temperature only.
 */
internal fun buildWeatherCard(context: Context): Pair<View, (WeatherProvider.Weather?) -> Unit> {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val accent = AppSettings.carAccentColor(context)

    val icon = ThermometerIconView(context, accent)
    val temp = TextView(context).apply {
        setTextColor(HOME_TEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
        typeface = AppFonts.black(context)
        fontFeatureSettings = "tnum"
        includeFontPadding = false
        textDirection = View.TEXT_DIRECTION_LTR
    }

    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(icon, LinearLayout.LayoutParams(dp(26), dp(36)))
        addView(temp, inkOnly(temp, "-0123456789°", LinearLayout.LayoutParams(wrap, wrap)).apply { marginStart = dp(10) })
    }

    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(14), dp(18), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Color.TRANSPARENT)
        }
        addView(row, LinearLayout.LayoutParams(wrap, wrap))
    }

    fun show(w: WeatherProvider.Weather?) {
        if (w == null) {
            icon.setMuted(true)
            temp.text = "--°"
            temp.setTextColor(HOME_TEXT_LO)
        } else {
            icon.setMuted(false)
            temp.text = "${w.temp}°"
            temp.setTextColor(HOME_TEXT)
        }
    }
    show(null)
    return card to ::show
}

/** Crisp vector-drawn thermometer glyph tinted with the active theme accent color. */
@SuppressLint("ViewConstructor")
private class ThermometerIconView(
    context: Context,
    private val accentColor: Int,
) : View(context) {
    private var muted = true

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun setMuted(muted: Boolean) {
        if (this.muted == muted) return
        this.muted = muted
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w / 0.72f, h)
        canvas.save()
        canvas.translate((w - s * 0.72f) / 2f, (h - s) / 2f)
        canvas.scale(s, s)

        val color = if (muted) Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)) else accentColor
        stroke.color = color
        stroke.strokeWidth = 0.065f
        fill.color = color

        // Outer thermometer stem + bulb outline
        val stemRect = RectF(0.25f, 0.08f, 0.47f, 0.68f)
        canvas.drawRoundRect(stemRect, 0.11f, 0.11f, stroke)
        canvas.drawCircle(0.36f, 0.78f, 0.17f, stroke)

        // Inner mercury bulb + column
        canvas.drawCircle(0.36f, 0.78f, 0.105f, fill)
        val mercuryRect = RectF(0.32f, 0.30f, 0.40f, 0.74f)
        canvas.drawRoundRect(mercuryRect, 0.04f, 0.04f, fill)

        // Small degree tick marks on the side
        stroke.strokeWidth = 0.045f
        canvas.drawLine(0.54f, 0.22f, 0.64f, 0.22f, stroke)
        canvas.drawLine(0.54f, 0.36f, 0.61f, 0.36f, stroke)
        canvas.drawLine(0.54f, 0.50f, 0.64f, 0.50f, stroke)

        canvas.restore()
    }
}
