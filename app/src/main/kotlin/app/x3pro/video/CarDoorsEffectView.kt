package app.x3pro.video

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import app.x3pro.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class CarDoorsState(
    val frontLeft: Boolean = false,
    val frontRight: Boolean = false,
    val rearLeft: Boolean = false,
    val rearRight: Boolean = false,
    val trunk: Boolean = false,
    val headlights: Boolean = false,
    val hazards: Boolean = false,
) {
    fun anyOpen(): Boolean = frontLeft || frontRight || rearLeft || rearRight || trunk

    fun summaryArabic(): String {
        val open = buildList {
            if (frontLeft) add("الأمامي الأيسر")
            if (frontRight) add("الأمامي الأيمن")
            if (rearLeft) add("الخلفي الأيسر")
            if (rearRight) add("الخلفي الأيمن")
            if (trunk) add("الصندوق")
        }
        return if (open.isEmpty()) "جميع الأبواب مغلقة" else "مفتوح: ${open.joinToString(" · ")}"
    }
}

/**
 * Interactive top-down Geely GX3 Pro view using a single base image
 * ([R.drawable.car_top_closed]) with dynamic 60fps Canvas neon effects
 * for each door, trunk, headlights, and hazard indicators.
 *
 * Tapping any door or the trunk toggles its preview state so the driver
 * can verify visual feedback even before live BCM telemetry is connected.
 */
class CarDoorsEffectView(
    context: Context,
    private val onStateChanged: ((CarDoorsState) -> Unit)? = null,
) : View(context) {

    private var state = CarDoorsState()
    private var pulse = 0f
    private val carRect = RectF()

    private val carBitmap: Bitmap? = runCatching {
        BitmapFactory.decodeResource(context.resources, R.drawable.car_top_closed)
    }.getOrNull()

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val wingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF7A59")
        textAlign = Paint.Align.CENTER
    }

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1400L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulse = it.animatedValue as Float
            if (state.anyOpen() || state.hazards) invalidate()
        }
    }

    fun setState(newState: CarDoorsState) {
        if (state == newState) return
        state = newState
        updateAnimationState()
        onStateChanged?.invoke(state)
        invalidate()
    }

    fun getState(): CarDoorsState = state

    private fun updateAnimationState() {
        val active = state.anyOpen() || state.hazards
        if (active && !animator.isRunning) animator.start()
        else if (!active && animator.isRunning) animator.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimationState()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Reserve horizontal space on left/right for open-door swing arcs
        val padH = w * 0.19f
        val padV = h * 0.05f
        val availW = (w - padH * 2f).coerceAtLeast(1f)
        val availH = (h - padV * 2f).coerceAtLeast(1f)

        val bmp = carBitmap
        val aspect = if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height else 0.5f
        val drawW: Float
        val drawH: Float
        if (availW / availH > aspect) {
            drawH = availH
            drawW = drawH * aspect
        } else {
            drawW = availW
            drawH = drawW / aspect
        }
        val left = (w - drawW) / 2f
        val top = (h - drawH) / 2f
        carRect.set(left, top, left + drawW, top + drawH)

        // Subtle under-car ambient shadow/halo
        val haloAlpha = if (state.anyOpen()) (48 + (pulse * 36).toInt()) else 28
        val haloColor = if (state.anyOpen()) Color.argb(haloAlpha, 255, 92, 56) else Color.argb(haloAlpha, 94, 211, 168)
        glowPaint.shader = RadialGradient(
            carRect.centerX(),
            carRect.centerY(),
            drawH * 0.58f,
            intArrayOf(haloColor, Color.TRANSPARENT),
            floatArrayOf(0.25f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawOval(
            carRect.left - drawW * 0.25f,
            carRect.top - drawH * 0.04f,
            carRect.right + drawW * 0.25f,
            carRect.bottom + drawH * 0.06f,
            glowPaint,
        )
        glowPaint.shader = null

        if (bmp != null) {
            canvas.drawBitmap(bmp, null, carRect, bmpPaint)
        }

        // Draw door & trunk open neon effects
        if (state.frontLeft) drawSideDoorEffect(canvas, isLeft = true, isFront = true)
        if (state.frontRight) drawSideDoorEffect(canvas, isLeft = false, isFront = true)
        if (state.rearLeft) drawSideDoorEffect(canvas, isLeft = true, isFront = false)
        if (state.rearRight) drawSideDoorEffect(canvas, isLeft = false, isFront = false)
        if (state.trunk) drawTrunkEffect(canvas)
        if (state.headlights) drawHeadlightsEffect(canvas)
        if (state.hazards) drawHazardsEffect(canvas)
    }

    private fun drawSideDoorEffect(canvas: Canvas, isLeft: Boolean, isFront: Boolean) {
        val cw = carRect.width()
        val ch = carRect.height()
        // Hinge coordinates along the car body edge
        val hingeX = if (isLeft) carRect.left + cw * 0.07f else carRect.right - cw * 0.07f
        val hingeY = if (isFront) carRect.top + ch * 0.34f else carRect.top + ch * 0.57f
        val doorLen = cw * 0.34f
        val swingAngleDeg = if (isLeft) 138.0 else 42.0 // opens outward & slightly back
        val rad = swingAngleDeg * PI / 180.0
        val tipX = hingeX + (cos(rad) * doorLen).toFloat()
        val tipY = hingeY + (sin(rad) * doorLen).toFloat()

        val alphaPulse = 150 + (pulse * 105).toInt()
        val outerColor = Color.argb((alphaPulse * 0.35f).toInt(), 255, 82, 50)
        val midColor = Color.argb((alphaPulse * 0.75f).toInt(), 255, 110, 64)
        val coreColor = Color.argb(alphaPulse, 255, 220, 190)

        // Glowing sector wedge between car body and open door
        val sweepStart = if (isLeft) 90f else 90f
        val sweepDelta = if (isLeft) 48f else -48f
        val sectorRect = RectF(hingeX - doorLen, hingeY - doorLen, hingeX + doorLen, hingeY + doorLen)
        val wedgePath = Path().apply {
            moveTo(hingeX, hingeY)
            arcTo(sectorRect, sweepStart, sweepDelta)
            close()
        }
        glowPaint.shader = RadialGradient(
            hingeX, hingeY, doorLen,
            intArrayOf(Color.argb((80 + pulse * 60).toInt(), 255, 92, 56), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(wedgePath, glowPaint)
        glowPaint.shader = null

        // Outer neon door bar + core highlight
        wingPaint.strokeWidth = cw * 0.07f
        wingPaint.color = outerColor
        canvas.drawLine(hingeX, hingeY, tipX, tipY, wingPaint)

        wingPaint.strokeWidth = cw * 0.035f
        wingPaint.color = midColor
        canvas.drawLine(hingeX, hingeY, tipX, tipY, wingPaint)

        wingPaint.strokeWidth = cw * 0.015f
        wingPaint.color = coreColor
        canvas.drawLine(hingeX, hingeY, tipX, tipY, wingPaint)

        // Pulsing outer arc
        arcPaint.strokeWidth = cw * 0.02f
        arcPaint.color = midColor
        canvas.drawArc(sectorRect, sweepStart, sweepDelta, false, arcPaint)
    }

    private fun drawTrunkEffect(canvas: Canvas) {
        val cw = carRect.width()
        val ch = carRect.height()
        val cx = carRect.centerX()
        val rearY = carRect.bottom - ch * 0.03f
        val radius = cw * 0.42f
        val alphaPulse = 150 + (pulse * 105).toInt()

        glowPaint.shader = RadialGradient(
            cx, rearY, radius,
            intArrayOf(
                Color.argb((110 + pulse * 80).toInt(), 255, 72, 66),
                Color.argb(35, 255, 72, 66),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, rearY + ch * 0.01f, radius, glowPaint)
        glowPaint.shader = null

        val arcRect = RectF(cx - cw * 0.32f, rearY - cw * 0.14f, cx + cw * 0.32f, rearY + cw * 0.20f)
        arcPaint.strokeWidth = cw * 0.03f
        arcPaint.color = Color.argb(alphaPulse, 255, 92, 82)
        canvas.drawArc(arcRect, 20f, 140f, false, arcPaint)

        labelPaint.textSize = cw * 0.08f
        labelPaint.color = Color.argb(alphaPulse, 255, 190, 180)
        canvas.drawText("OPEN", cx, rearY + cw * 0.13f, labelPaint)
    }

    private fun drawHeadlightsEffect(canvas: Canvas) {
        val cw = carRect.width()
        val ch = carRect.height()
        val topY = carRect.top + ch * 0.04f
        val leftX = carRect.left + cw * 0.22f
        val rightX = carRect.right - cw * 0.22f
        val beamLen = ch * 0.12f

        for (lx in listOf(leftX, rightX)) {
            glowPaint.shader = LinearGradient(
                lx, topY, lx, topY - beamLen,
                intArrayOf(Color.argb(135, 130, 215, 255), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
            val path = Path().apply {
                moveTo(lx - cw * 0.08f, topY)
                lineTo(lx + cw * 0.08f, topY)
                lineTo(lx + cw * 0.16f, topY - beamLen)
                lineTo(lx - cw * 0.16f, topY - beamLen)
                close()
            }
            canvas.drawPath(path, glowPaint)
        }
        glowPaint.shader = null
    }

    private fun drawHazardsEffect(canvas: Canvas) {
        val alpha = (60 + pulse * 170).toInt()
        val cw = carRect.width()
        val ch = carRect.height()
        val r = cw * 0.11f
        val points = listOf(
            carRect.left + cw * 0.15f to carRect.top + ch * 0.09f,
            carRect.right - cw * 0.15f to carRect.top + ch * 0.09f,
            carRect.left + cw * 0.14f to carRect.bottom - ch * 0.08f,
            carRect.right - cw * 0.14f to carRect.bottom - ch * 0.08f,
        )
        for ((px, py) in points) {
            glowPaint.shader = RadialGradient(
                px, py, r,
                intArrayOf(Color.argb(alpha, 255, 180, 32), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(px, py, r, glowPaint)
        }
        glowPaint.shader = null
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && !carRect.isEmpty) {
            val nx = (event.x - carRect.left) / carRect.width()
            val ny = (event.y - carRect.top) / carRect.height()
            val next = when {
                ny >= 0.78f -> state.copy(trunk = !state.trunk)
                ny <= 0.22f -> state.copy(headlights = !state.headlights)
                nx < 0.5f && ny < 0.55f -> state.copy(frontLeft = !state.frontLeft)
                nx >= 0.5f && ny < 0.55f -> state.copy(frontRight = !state.frontRight)
                nx < 0.5f -> state.copy(rearLeft = !state.rearLeft)
                else -> state.copy(rearRight = !state.rearRight)
            }
            setState(next)
            performClick()
            return true
        }
        return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
