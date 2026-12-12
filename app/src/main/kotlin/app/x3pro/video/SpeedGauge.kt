package app.x3pro.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.util.TypedValue
import android.view.View
import app.x3pro.i18n.AppFonts
import app.x3pro.settings.AppSettings

object SpeedThemes {
    data class Theme(val arcColor: Int, val trackColor: Int, val textColor: Int, val unitColor: Int)

    fun get(context: Context): Theme = when (AppSettings.speedTheme(context)) {
        "sport_red" -> Theme(
            arcColor = Color.parseColor("#FF4D5A"),
            trackColor = Color.parseColor("#2A161A"),
            textColor = Color.WHITE,
            unitColor = Color.parseColor("#C79AA0"),
        )
        "ocean_blue" -> Theme(
            arcColor = Color.parseColor("#3C9BE8"),
            trackColor = Color.parseColor("#162330"),
            textColor = Color.WHITE,
            unitColor = Color.parseColor("#92B0C9"),
        )
        "amber_gold" -> Theme(
            arcColor = Color.parseColor("#E3C56B"),
            trackColor = Color.parseColor("#2A2416"),
            textColor = Color.parseColor("#F5EEDA"),
            unitColor = Color.parseColor("#B8AA88"),
        )
        else -> Theme(
            arcColor = Color.parseColor("#5ED3A8"),
            trackColor = Color.parseColor("#22272A"),
            textColor = Color.WHITE,
            unitColor = Color.parseColor("#9AA0A4"),
        )
    }
}

/**
 * Circular speed gauge supporting both GPS and live OBD-II speed,
 * styled with the user's chosen speedometer theme.
 */
@SuppressLint("ViewConstructor")
class SpeedGauge(context: Context) : View(context) {

    private val maxKmh = 200f
    private var kmh = 0f
    private var externalSpeed: Float? = null

    private val theme = SpeedThemes.get(context)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = theme.trackColor
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = theme.arcColor
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textColor
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.unitColor
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val oval = RectF()

    private val lm = context.getSystemService(LocationManager::class.java)
    private val listener = LocationListener { loc -> onLocation(loc) }
    private var hasFix = false

    fun setObdSpeed(speedKmh: Int?) {
        externalSpeed = speedKmh?.toFloat()
        invalidate()
    }

    private fun onLocation(loc: Location) {
        hasFix = true
        val v = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        kmh = if (v < 1.5f) 0f else v
        invalidate()
    }

    private fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!hasPermission()) return
        try {
            lm.getProviders(true).forEach { p ->
                lm.getLastKnownLocation(p)?.let { onLocation(it) }
                lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
            }
        } catch (_: SecurityException) {
        }
    }

    override fun onDetachedFromWindow() {
        runCatching { lm.removeUpdates(listener) }
        super.onDetachedFromWindow()
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#88FFFFFF"); strokeCap = Paint.Cap.ROUND }
    private val scaleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B0BEC5"); textAlign = Paint.Align.CENTER
        typeface = AppFonts.bold(context)
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#FF5252") }
    private val needleShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(110, 0, 0, 0) }
    private val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#262B2E") }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val needlePath = android.graphics.Path()

    override fun onDraw(canvas: Canvas) {
        val accent = AppSettings.carAccentColor(context)
        arcPaint.color = accent
        hubRing.color = accent

        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val pad = minOf(w, h) * 0.11f
        val r = minOf(w, h) / 2f - pad
        if (r <= 0f) return

        val stroke = (r * 0.085f).coerceAtLeast(6f)
        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        hubRing.strokeWidth = stroke * 0.25f

        val oval = RectF(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(oval, 135f, 270f, false, trackPaint)

        val displaySpeed = externalSpeed ?: kmh
        val maxSpeed = 220f
        val frac = (displaySpeed / maxSpeed).coerceIn(0f, 1f)
        if (frac > 0f) canvas.drawArc(oval, 135f, 270f * frac, false, arcPaint)

        // Ticks & scale numbers (0..220 step 20)
        scaleTextPaint.textSize = (r * 0.145f).coerceAtLeast(11f)
        for (v in 0..220 step 10) {
            val major = v % 20 == 0
            val deg = 135.0 + (v / maxSpeed) * 270.0
            val rad = Math.toRadians(deg)
            val cosA = kotlin.math.cos(rad).toFloat()
            val sinA = kotlin.math.sin(rad).toFloat()
            val rOut = r - stroke * 0.65f
            val rIn = rOut - (if (major) r * 0.11f else r * 0.06f)
            tickPaint.strokeWidth = if (major) 3.5f else 1.8f
            tickPaint.color = if (v <= displaySpeed) accent else Color.parseColor("#66FFFFFF")
            canvas.drawLine(cx + rIn * cosA, cy + rIn * sinA, cx + rOut * cosA, cy + rOut * sinA, tickPaint)
            if (major) {
                val rt = r - stroke * 0.65f - r * 0.22f
                canvas.drawText(v.toString(), cx + rt * cosA, cy + rt * sinA + scaleTextPaint.textSize * 0.35f, scaleTextPaint)
            }
        }

        // Pro tapered needle
        val needleDeg = 135.0 + frac * 270.0
        val nRad = Math.toRadians(needleDeg)
        val pRad = Math.toRadians(needleDeg + 90.0)
        val tipLen = r * 0.78f
        val tailLen = r * 0.18f
        val baseHalf = (r * 0.045f).coerceAtLeast(4f)
        val tipX = cx + tipLen * kotlin.math.cos(nRad).toFloat()
        val tipY = cy + tipLen * kotlin.math.sin(nRad).toFloat()
        val tailX = cx - tailLen * kotlin.math.cos(nRad).toFloat()
        val tailY = cy - tailLen * kotlin.math.sin(nRad).toFloat()
        val ox = baseHalf * kotlin.math.cos(pRad).toFloat()
        val oy = baseHalf * kotlin.math.sin(pRad).toFloat()

        needlePath.reset()
        needlePath.moveTo(tipX, tipY)
        needlePath.lineTo(tailX + ox, tailY + oy)
        needlePath.lineTo(tailX - ox, tailY - oy)
        needlePath.close()
        canvas.save(); canvas.translate(2f, 3f); canvas.drawPath(needlePath, needleShadow); canvas.restore()
        canvas.drawPath(needlePath, needlePaint)

        val hubR = (r * 0.11f).coerceAtLeast(8f)
        canvas.drawCircle(cx, cy, hubR, hubPaint)
        canvas.drawCircle(cx, cy, hubR, hubRing)

        // Digital speed cleanly in lower open sector
        numberPaint.textSize = (r * 0.36f).coerceAtLeast(20f)
        unitPaint.textSize = (r * 0.14f).coerceAtLeast(10f)
        val label = displaySpeed.toInt().toString()
        val baseY = cy + r * 0.58f
        canvas.drawText(label, cx, baseY, numberPaint)
        canvas.drawText("كم/س", cx, baseY + unitPaint.textSize * 1.45f, unitPaint)
    }
}

class RpmGauge(context: Context) : View(context) {
    private var rpmValue: Int? = null
    private val theme = SpeedThemes.get(context)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = theme.trackColor
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#3C9BE8")
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textColor
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.unitColor
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val oval = RectF()

    fun setRpm(rpm: Int?) {
        rpmValue = rpm
        invalidate()
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val scaleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B0BEC5"); textAlign = Paint.Align.CENTER
        typeface = AppFonts.bold(context)
    }
    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#FF5252") }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#FF5252") }
    private val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#262B2E") }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val needlePath = android.graphics.Path()

    override fun onDraw(canvas: Canvas) {
        val accent = AppSettings.carAccentColor(context)
        arcPaint.color = accent
        hubRing.color = accent

        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val pad = minOf(w, h) * 0.11f
        val r = minOf(w, h) / 2f - pad
        if (r <= 0f) return

        val stroke = (r * 0.085f).coerceAtLeast(6f)
        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        redPaint.strokeWidth = stroke
        hubRing.strokeWidth = stroke * 0.25f

        val oval = RectF(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(oval, 135f, 270f, false, trackPaint)
        // Redline zone 6000..8000 RPM
        canvas.drawArc(oval, 135f + 270f * 0.75f, 270f * 0.25f, false, redPaint)

        val rpm = (rpmValue ?: 0).toFloat()
        val maxRpm = 8000f
        val frac = (rpm / maxRpm).coerceIn(0f, 1f)
        if (frac > 0f) canvas.drawArc(oval, 135f, 270f * frac, false, if (rpm >= 6000) redPaint else arcPaint)

        scaleTextPaint.textSize = (r * 0.16f).coerceAtLeast(11f)
        for (i in 0..16) {
            val major = i % 2 == 0
            val v = i * 500f
            val deg = 135.0 + (v / maxRpm) * 270.0
            val rad = Math.toRadians(deg)
            val cosA = kotlin.math.cos(rad).toFloat()
            val sinA = kotlin.math.sin(rad).toFloat()
            val rOut = r - stroke * 0.65f
            val rIn = rOut - (if (major) r * 0.11f else r * 0.06f)
            tickPaint.strokeWidth = if (major) 3.5f else 1.8f
            tickPaint.color = if (v >= 6000f) Color.parseColor("#FF5252") else if (v <= rpm) accent else Color.parseColor("#66FFFFFF")
            canvas.drawLine(cx + rIn * cosA, cy + rIn * sinA, cx + rOut * cosA, cy + rOut * sinA, tickPaint)
            if (major) {
                val rt = r - stroke * 0.65f - r * 0.22f
                canvas.drawText((i / 2).toString(), cx + rt * cosA, cy + rt * sinA + scaleTextPaint.textSize * 0.35f, scaleTextPaint)
            }
        }

        val needleDeg = 135.0 + frac * 270.0
        val nRad = Math.toRadians(needleDeg)
        val pRad = Math.toRadians(needleDeg + 90.0)
        val tipLen = r * 0.78f
        val tailLen = r * 0.18f
        val baseHalf = (r * 0.045f).coerceAtLeast(4f)
        val tipX = cx + tipLen * kotlin.math.cos(nRad).toFloat()
        val tipY = cy + tipLen * kotlin.math.sin(nRad).toFloat()
        val tailX = cx - tailLen * kotlin.math.cos(nRad).toFloat()
        val tailY = cy - tailLen * kotlin.math.sin(nRad).toFloat()
        val ox = baseHalf * kotlin.math.cos(pRad).toFloat()
        val oy = baseHalf * kotlin.math.sin(pRad).toFloat()

        needlePath.reset()
        needlePath.moveTo(tipX, tipY)
        needlePath.lineTo(tailX + ox, tailY + oy)
        needlePath.lineTo(tailX - ox, tailY - oy)
        needlePath.close()
        canvas.drawPath(needlePath, needlePaint)

        val hubR = (r * 0.11f).coerceAtLeast(8f)
        canvas.drawCircle(cx, cy, hubR, hubPaint)
        canvas.drawCircle(cx, cy, hubR, hubRing)

        numberPaint.textSize = (r * 0.33f).coerceAtLeast(18f)
        unitPaint.textSize = (r * 0.14f).coerceAtLeast(10f)
        val label = String.format(java.util.Locale.ROOT, "%.1f", rpm / 1000f)
        val baseY = cy + r * 0.58f
        canvas.drawText(label, cx, baseY, numberPaint)
        canvas.drawText("RPM x1000", cx, baseY + unitPaint.textSize * 1.45f, unitPaint)
    }
}
