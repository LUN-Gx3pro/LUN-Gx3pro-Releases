package app.x3pro.video

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat

/**
 * Provides frameless, fill-less icon drawables for the Car Home Screen tiles
 * across three distinct visual themes:
 * - "classic": Original bundled colored icons
 * - "feminine": Soft rose-pink / sakura / lavender / champagne-gold palette
 * - "sporty": Electric cyan / racing red / neon lime / turbo amber palette
 */
object TileIconThemes {

    fun resolve(
        context: Context,
        key: String,
        fallbackRes: Int,
        theme: String,
        shape: String = "frameless",
    ): Drawable? {
        val base: Drawable? = if (ThemePackManager.isCustomTheme(theme)) {
            ThemePackManager.resolveCustomIcon(context, key, theme)
                ?: ContextCompat.getDrawable(context, fallbackRes)
        } else {
            when (theme) {
                "feminine", "sporty" -> ThemedTileDrawable(key, theme)
                else -> ContextCompat.getDrawable(context, fallbackRes)
            }
        }
        if (base == null || shape == "frameless") return base
        val accent = app.x3pro.settings.AppSettings.carAccentColor(context)
        return ShapedTileDrawable(base, shape, accent)
    }
}

private class ThemedTileDrawable(
    private val key: String,
    private val style: String,
) : Drawable() {

    private val isFem = style == "feminine"

    // Palette per theme
    private val cPrimary = if (isFem) Color.parseColor("#F472B6") else Color.parseColor("#00E5FF")
    private val cSecondary = if (isFem) Color.parseColor("#C084FC") else Color.parseColor("#FF3D00")
    private val cAccent = if (isFem) Color.parseColor("#FDE68A") else Color.parseColor("#76FF03")
    private val cWarm = if (isFem) Color.parseColor("#FB7185") else Color.parseColor("#FFAB00")

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).toFloat()
        if (size <= 0f) return

        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val u = size / 100f // normalized 0..100 coordinate unit

        canvas.save()
        canvas.translate(cx - 50f * u, cy - 50f * u)

        val grad = LinearGradient(
            12f * u, 12f * u, 88f * u, 88f * u,
            intArrayOf(cPrimary, cSecondary),
            null,
            Shader.TileMode.CLAMP,
        )

        strokePaint.shader = grad
        strokePaint.strokeWidth = (if (isFem) 5.8f else 6.6f) * u
        glowPaint.shader = null
        glowPaint.color = cPrimary
        glowPaint.alpha = 55
        glowPaint.strokeWidth = 11f * u
        fillPaint.shader = grad

        when (key) {
            "tile_mirror" -> drawPhoneMirror(canvas, u)
            "tile_youtube" -> drawYouTube(canvas, u)
            "tile_youtube_music" -> drawYouTubeMusic(canvas, u)
            "tile_drama_live" -> drawDramaLive(canvas, u)
            "tile_radio" -> drawRadio(canvas, u)
            "tile_quran" -> drawQuran(canvas, u)
            "tile_readings" -> drawReadings(canvas, u)
            "tile_cvt" -> drawCvt(canvas, u)
            "tile_guide" -> drawGuide(canvas, u)
            "tile_prayer" -> drawPrayer(canvas, u)
            "tile_assistant" -> drawAssistant(canvas, u)
            "tile_settings" -> drawSettings(canvas, u)
            else -> drawStarFallback(canvas, u)
        }

        canvas.restore()
    }

    private fun drawPhoneMirror(c: Canvas, u: Float) {
        val r = RectF(22f * u, 14f * u, 60f * u, 86f * u)
        c.drawRoundRect(r, 9f * u, 9f * u, glowPaint)
        c.drawRoundRect(r, 9f * u, 9f * u, strokePaint)
        // Home bar
        strokePaint.shader = null
        strokePaint.color = cAccent
        c.drawLine(34f * u, 77f * u, 48f * u, 77f * u, strokePaint)
        // Cast waves
        strokePaint.color = cWarm
        c.drawArc(RectF(52f * u, 26f * u, 78f * u, 52f * u), -65f, 130f, false, strokePaint)
        c.drawArc(RectF(56f * u, 16f * u, 90f * u, 62f * u), -65f, 130f, false, strokePaint)
    }

    private fun drawYouTube(c: Canvas, u: Float) {
        val r = RectF(10f * u, 22f * u, 90f * u, 78f * u)
        strokePaint.shader = null
        strokePaint.color = if (isFem) cWarm else cSecondary
        glowPaint.color = strokePaint.color
        c.drawRoundRect(r, 18f * u, 18f * u, glowPaint)
        c.drawRoundRect(r, 18f * u, 18f * u, strokePaint)
        val play = Path().apply {
            moveTo(42f * u, 37f * u)
            lineTo(66f * u, 50f * u)
            lineTo(42f * u, 63f * u)
            close()
        }
        fillPaint.shader = null
        fillPaint.color = if (isFem) cAccent else Color.WHITE
        c.drawPath(play, fillPaint)
    }

    private fun drawYouTubeMusic(c: Canvas, u: Float) {
        strokePaint.shader = null
        strokePaint.color = if (isFem) cWarm else cSecondary
        glowPaint.color = strokePaint.color
        c.drawCircle(50f * u, 50f * u, 37f * u, glowPaint)
        c.drawCircle(50f * u, 50f * u, 37f * u, strokePaint)
        strokePaint.color = if (isFem) cAccent else Color.WHITE
        c.drawCircle(50f * u, 50f * u, 22f * u, strokePaint)
        val play = Path().apply {
            moveTo(43f * u, 39f * u)
            lineTo(63f * u, 50f * u)
            lineTo(43f * u, 61f * u)
            close()
        }
        fillPaint.shader = null
        fillPaint.color = if (isFem) cAccent else Color.WHITE
        c.drawPath(play, fillPaint)
    }

    private fun drawDramaLive(c: Canvas, u: Float) {
        val r = RectF(12f * u, 20f * u, 88f * u, 80f * u)
        c.drawRoundRect(r, 14f * u, 14f * u, glowPaint)
        c.drawRoundRect(r, 14f * u, 14f * u, strokePaint)
        strokePaint.shader = null
        strokePaint.color = cAccent
        c.drawLine(14f * u, 35f * u, 86f * u, 35f * u, strokePaint)
        c.drawLine(32f * u, 21f * u, 24f * u, 35f * u, strokePaint)
        c.drawLine(56f * u, 21f * u, 48f * u, 35f * u, strokePaint)
        val play = Path().apply {
            moveTo(43f * u, 46f * u)
            lineTo(63f * u, 58f * u)
            lineTo(43f * u, 70f * u)
            close()
        }
        fillPaint.shader = null
        fillPaint.color = cWarm
        c.drawPath(play, fillPaint)
    }

    private fun drawRadio(c: Canvas, u: Float) {
        // Antenna
        strokePaint.shader = null
        strokePaint.color = cAccent
        c.drawLine(28f * u, 32f * u, 68f * u, 14f * u, strokePaint)
        // Body
        strokePaint.shader = LinearGradient(12f * u, 32f * u, 88f * u, 84f * u, cPrimary, cSecondary, Shader.TileMode.CLAMP)
        val r = RectF(12f * u, 32f * u, 88f * u, 84f * u)
        c.drawRoundRect(r, 14f * u, 14f * u, glowPaint)
        c.drawRoundRect(r, 14f * u, 14f * u, strokePaint)
        // Speaker circle & dial
        strokePaint.shader = null
        strokePaint.color = cWarm
        c.drawCircle(35f * u, 58f * u, 13f * u, strokePaint)
        strokePaint.color = cAccent
        c.drawLine(58f * u, 49f * u, 76f * u, 49f * u, strokePaint)
        c.drawLine(58f * u, 60f * u, 76f * u, 60f * u, strokePaint)
        c.drawCircle(67f * u, 72f * u, 4f * u, fillPaint.apply { shader = null; color = cPrimary })
    }

    private fun drawQuran(c: Canvas, u: Float) {
        // Open book pages
        val book = Path().apply {
            moveTo(50f * u, 30f * u)
            quadTo(30f * u, 22f * u, 12f * u, 30f * u)
            lineTo(12f * u, 72f * u)
            quadTo(30f * u, 64f * u, 50f * u, 74f * u)
            quadTo(70f * u, 64f * u, 88f * u, 72f * u)
            lineTo(88f * u, 30f * u)
            quadTo(70f * u, 22f * u, 50f * u, 30f * u)
            close()
        }
        c.drawPath(book, glowPaint)
        c.drawPath(book, strokePaint)
        c.drawLine(50f * u, 30f * u, 50f * u, 74f * u, strokePaint)
        // Rahl / stand
        strokePaint.shader = null
        strokePaint.color = cAccent
        c.drawLine(32f * u, 88f * u, 50f * u, 74f * u, strokePaint)
        c.drawLine(68f * u, 88f * u, 50f * u, 74f * u, strokePaint)
    }

    private fun drawReadings(c: Canvas, u: Float) {
        val arc = RectF(14f * u, 18f * u, 86f * u, 90f * u)
        c.drawArc(arc, 150f, 240f, false, glowPaint)
        c.drawArc(arc, 150f, 240f, false, strokePaint)
        // Pulse wave
        val pulse = Path().apply {
            moveTo(22f * u, 58f * u)
            lineTo(36f * u, 58f * u)
            lineTo(44f * u, 38f * u)
            lineTo(54f * u, 70f * u)
            lineTo(62f * u, 52f * u)
            lineTo(78f * u, 52f * u)
        }
        strokePaint.shader = null
        strokePaint.color = cAccent
        c.drawPath(pulse, strokePaint)
    }

    private fun drawCvt(c: Canvas, u: Float) {
        val arc = RectF(12f * u, 16f * u, 88f * u, 92f * u)
        c.drawArc(arc, 160f, 220f, false, glowPaint)
        c.drawArc(arc, 160f, 220f, false, strokePaint)
        // Needle
        strokePaint.shader = null
        strokePaint.color = cWarm
        c.drawLine(50f * u, 56f * u, 72f * u, 36f * u, strokePaint)
        fillPaint.shader = null
        fillPaint.color = cAccent
        c.drawCircle(50f * u, 56f * u, 6f * u, fillPaint)
        // Gear bar
        strokePaint.color = cAccent
        c.drawLine(32f * u, 80f * u, 68f * u, 80f * u, strokePaint)
    }

    private fun drawGuide(c: Canvas, u: Float) {
        c.drawCircle(50f * u, 50f * u, 36f * u, glowPaint)
        c.drawCircle(50f * u, 50f * u, 36f * u, strokePaint)
        val needle = Path().apply {
            moveTo(64f * u, 36f * u)
            lineTo(54f * u, 54f * u)
            lineTo(36f * u, 64f * u)
            lineTo(46f * u, 46f * u)
            close()
        }
        strokePaint.shader = null
        strokePaint.color = cAccent
        c.drawPath(needle, strokePaint)
    }

    private fun drawPrayer(c: Canvas, u: Float) {
        // Dome + minarets
        val dome = Path().apply {
            moveTo(22f * u, 82f * u)
            lineTo(22f * u, 54f * u)
            quadTo(22f * u, 32f * u, 50f * u, 24f * u)
            quadTo(78f * u, 32f * u, 78f * u, 54f * u)
            lineTo(78f * u, 82f * u)
            close()
        }
        c.drawPath(dome, glowPaint)
        c.drawPath(dome, strokePaint)
        // Crescent on top
        strokePaint.shader = null
        strokePaint.color = cAccent
        c.drawArc(RectF(42f * u, 8f * u, 58f * u, 22f * u), 30f, 250f, false, strokePaint)
        // Door arch
        strokePaint.color = cWarm
        c.drawArc(RectF(39f * u, 56f * u, 61f * u, 86f * u), 180f, 180f, false, strokePaint)
    }

    private fun drawAssistant(c: Canvas, u: Float) {
        val star = Path().apply {
            moveTo(50f * u, 12f * u)
            quadTo(53f * u, 47f * u, 88f * u, 50f * u)
            quadTo(53f * u, 53f * u, 50f * u, 88f * u)
            quadTo(47f * u, 53f * u, 12f * u, 50f * u)
            quadTo(47f * u, 47f * u, 50f * u, 12f * u)
            close()
        }
        c.drawPath(star, glowPaint)
        c.drawPath(star, strokePaint)
        fillPaint.shader = null
        fillPaint.color = cAccent
        c.drawCircle(76f * u, 22f * u, 4.5f * u, fillPaint)
    }

    private fun drawSettings(c: Canvas, u: Float) {
        c.drawCircle(50f * u, 50f * u, 16f * u, strokePaint)
        c.drawCircle(50f * u, 50f * u, 30f * u, glowPaint)
        strokePaint.shader = null
        strokePaint.color = cPrimary
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val x1 = (50.0 + 27.0 * kotlin.math.cos(a)).toFloat() * u
            val y1 = (50.0 + 27.0 * kotlin.math.sin(a)).toFloat() * u
            val x2 = (50.0 + 38.0 * kotlin.math.cos(a)).toFloat() * u
            val y2 = (50.0 + 38.0 * kotlin.math.sin(a)).toFloat() * u
            c.drawLine(x1, y1, x2, y2, strokePaint)
        }
        fillPaint.shader = null
        fillPaint.color = cAccent
        c.drawCircle(50f * u, 50f * u, 5.5f * u, fillPaint)
    }

    private fun drawStarFallback(c: Canvas, u: Float) {
        c.drawCircle(50f * u, 50f * u, 30f * u, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}


private class ShapedTileDrawable(
    private val inner: Drawable,
    private val shape: String,
    private val accentColor: Int,
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(128, 16, 20, 26)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(
            185,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor),
        )
    }
    private val clipPath = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h)
        val cx = b.left + w / 2f
        val cy = b.top + h / 2f
        val strokeW = (s * 0.032f).coerceAtLeast(2f)
        strokePaint.strokeWidth = strokeW
        val half = s / 2f - strokeW

        clipPath.reset()
        when (shape) {
            "circle" -> clipPath.addCircle(cx, cy, half, Path.Direction.CW)
            "squircle" -> {
                val r = s * 0.26f
                clipPath.addRoundRect(
                    RectF(cx - half, cy - half, cx + half, cy + half),
                    r, r, Path.Direction.CW
                )
            }
            "hex" -> {
                for (i in 0 until 6) {
                    val ang = Math.toRadians((60 * i - 30).toDouble())
                    val px = cx + (half * Math.cos(ang)).toFloat()
                    val py = cy + (half * Math.sin(ang)).toFloat()
                    if (i == 0) clipPath.moveTo(px, py) else clipPath.lineTo(px, py)
                }
                clipPath.close()
            }
            else -> clipPath.addRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), Path.Direction.CW)
        }

        canvas.drawPath(clipPath, fillPaint)
        canvas.drawPath(clipPath, strokePaint)

        val pad = (s * 0.19f).toInt()
        inner.setBounds(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad)
        inner.draw(canvas)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = (128 * alpha) / 255
        strokePaint.alpha = (185 * alpha) / 255
        inner.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        inner.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
