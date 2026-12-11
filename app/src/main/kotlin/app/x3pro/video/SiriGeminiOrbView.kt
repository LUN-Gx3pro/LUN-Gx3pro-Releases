package app.x3pro.video

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import app.x3pro.settings.AppSettings
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Brand-neutral, abstract circular voice assistant orb: a dark smoked-glass
 * sphere surrounded by organic, fluid circular neon energy rings that morph and
 * scale smoothly with speech volume.
 */
class SiriGeminiOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class OrbState { IDLE, LISTENING, THINKING, SPEAKING }

    private var state: OrbState = OrbState.IDLE
    private var targetLevel = 0.08f
    private var smoothLevel = 0.08f
    private var lastFrameMs = 0L
    private var phase = 0f
    private var animating = false
    var logoOnly: Boolean = true
    var staticIdle: Boolean = false

    private val ringPath = Path()

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ringGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ringCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!animating) return
            val now = SystemClock.uptimeMillis()
            val dt = if (lastFrameMs == 0L) 0.016f else ((now - lastFrameMs).coerceIn(1L, 64L) / 1000f)
            lastFrameMs = now

            val speed = when (state) {
                OrbState.THINKING -> 3.4f
                OrbState.SPEAKING -> 2.8f
                OrbState.LISTENING -> 2.2f
                OrbState.IDLE -> 1.1f
            }
            phase += dt * speed
            if (phase > (2f * PI).toFloat() * 100f) phase -= (2f * PI).toFloat() * 100f

            val autoTarget = when (state) {
                OrbState.THINKING -> 0.45f + 0.14f * sin(phase * 1.4f)
                OrbState.SPEAKING -> 0.58f + 0.16f * sin(phase * 2.1f)
                OrbState.LISTENING -> targetLevel.coerceIn(0.12f, 1.0f)
                OrbState.IDLE -> 0.08f
            }
            smoothLevel += (autoTarget - smoothLevel) * 0.24f
            invalidate()
            postDelayed(this, if (state == OrbState.IDLE) 66L else 33L)
        }
    }

    private fun updateAnimating() {
        val shouldRun = isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE && !(staticIdle && state == OrbState.IDLE)
        if (shouldRun && !animating) {
            animating = true
            lastFrameMs = 0L
            postOnAnimation(frameRunnable)
        } else if (!shouldRun && animating) {
            animating = false
            removeCallbacks(frameRunnable)
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimating()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimating()
    }

    private var neonBlur: BlurMaskFilter? = null
    private var neonBlurRadius = -1f
    private fun neonFilter(radius: Float): BlurMaskFilter {
        val cached = neonBlur
        if (cached != null && radius == neonBlurRadius) return cached
        return BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL).also { neonBlur = it; neonBlurRadius = radius }
    }

    fun setState(newState: OrbState) {
        if (state == newState) return
        state = newState
        if (newState != OrbState.LISTENING) targetLevel = 0.08f
        updateAnimating()
        invalidate()
    }

    fun setRmsDb(rmsDb: Float) {
        targetLevel = ((rmsDb + 2f) / 12f).coerceIn(0.10f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        updateAnimating()
    }

    override fun onDetachedFromWindow() {
        animating = false
        removeCallbacks(frameRunnable)
        super.onDetachedFromWindow()
    }

    private fun paletteColors(): Triple<Int, Int, Int> {
        val accent = AppSettings.carAccentColor(context)
        return when (state) {
            OrbState.THINKING -> Triple(Color.parseColor("#00E5FF"), Color.parseColor("#AA00FF"), Color.parseColor("#E1BEE7"))
            OrbState.SPEAKING -> Triple(Color.parseColor("#5ED3A8"), Color.parseColor("#00E676"), Color.parseColor("#B9F6CA"))
            else -> if (AppSettings.carTheme(context) == "gold") {
                Triple(Color.parseColor("#FFD54F"), Color.parseColor("#FF8F00"), Color.parseColor("#FFF8E1"))
            } else {
                Triple(accent, Color.parseColor("#2979FF"), Color.parseColor("#80F5FF"))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val scaleFactor = 0.92f + smoothLevel * 0.18f
        val baseR = minOf(w, h) * 0.30f * scaleFactor
        val (primaryNeon, secondaryNeon, highlightNeon) = paletteColors()

        // 1. Organic flowing circular neon energy rings around the sphere
        val ringConfigs = listOf(
            Triple(3, 1.0f, primaryNeon),
            Triple(4, -0.85f, secondaryNeon),
            Triple(5, 0.65f, highlightNeon),
        )
        val steps = 72
        for ((idx, cfg) in ringConfigs.withIndex()) {
            val (lobes, speedMult, color) = cfg
            val wobbleAmp = baseR * (0.06f + smoothLevel * 0.14f) * (1f - idx * 0.15f)
            val ringR = baseR * (1.14f + idx * 0.05f)
            ringPath.reset()
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * (2f * PI).toFloat()
                val wave = sin(theta * lobes + phase * speedMult + idx * 1.1f) * wobbleAmp
                val r = ringR + wave
                val x = cx + cos(theta) * r
                val y = cy + sin(theta) * r
                if (i == 0) ringPath.moveTo(x, y) else ringPath.lineTo(x, y)
            }
            ringPath.close()

            ringGlowPaint.color = Color.argb((120 + smoothLevel * 90).toInt().coerceIn(80, 220), Color.red(color), Color.green(color), Color.blue(color))
            ringGlowPaint.strokeWidth = dp(4.0f - idx * 0.6f)
            ringGlowPaint.maskFilter = neonFilter(dp(5f))
            canvas.drawPath(ringPath, ringGlowPaint)

            ringCorePaint.color = color
            ringCorePaint.strokeWidth = dp(1.8f - idx * 0.3f)
            ringCorePaint.alpha = 215
            canvas.drawPath(ringPath, ringCorePaint)
        }

        // 2. Dark smoked-glass sphere core
        corePaint.shader = RadialGradient(
            cx - baseR * 0.25f,
            cy - baseR * 0.25f,
            baseR * 1.15f,
            intArrayOf(
                Color.parseColor("#24303B"),
                Color.parseColor("#11161C"),
                Color.parseColor("#080A0D"),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, baseR, corePaint)

        // Subtle curved glass highlight on upper-left of sphere
        sheenPaint.shader = LinearGradient(
            cx - baseR, cy - baseR, cx + baseR * 0.4f, cy + baseR * 0.4f,
            intArrayOf(Color.argb(72, 255, 255, 255), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, baseR * 0.92f, sheenPaint)

        // Crisp subtle rim around the glass sphere
        rimPaint.color = Color.argb(140, Color.red(primaryNeon), Color.green(primaryNeon), Color.blue(primaryNeon))
        rimPaint.strokeWidth = dp(1.4f)
        canvas.drawCircle(cx, cy, baseR, rimPaint)
    }
}
