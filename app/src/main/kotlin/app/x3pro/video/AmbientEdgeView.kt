package app.x3pro.video

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.SweepGradient
import android.media.audiofx.Visualizer
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import app.x3pro.settings.AppSettings
import app.x3pro.widgets.NowPlayingInfo
import kotlin.math.PI
import kotlin.math.sin

/**
 * Non-interactive edge ambient lighting ("lumière d'ambiance") around the car
 * display. Supports animated RGB spectrum or active theme color, configurable
 * edge spread range, and hybrid music reactivity via [Visualizer] + [NowPlayingInfo].
 */
class AmbientEdgeView(context: Context) : View(context) {

    private var visualizer: Visualizer? = null
    @Volatile private var liveAudioEnergy = 0f
    private var smoothedEnergy = 0.25f
    private var phase = 0f
    private var lastInvalidateAt = 0L

    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rgbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sweepMatrix = Matrix()

    private val animator = ValueAnimator.ofFloat(0f, (2f * PI).toFloat()).apply {
        duration = 3600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            if (visibility != VISIBLE || windowVisibility != VISIBLE) return@addUpdateListener
            val now = android.os.SystemClock.uptimeMillis()
            val intervalMs = if (NowPlayingInfo.isPlaying || liveAudioEnergy > 0.04f) 55L else 130L
            if (now - lastInvalidateAt >= intervalMs) {
                lastInvalidateAt = now
                updateSmoothedEnergy()
                invalidate()
            }
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun updateSmoothedEnergy() {
        val target = when {
            liveAudioEnergy > 0.03f -> (0.32f + liveAudioEnergy * 0.68f).coerceIn(0.28f, 1f)
            NowPlayingInfo.isPlaying -> 0.52f + 0.34f * ((sin(phase * 2.0) + 1.0) * 0.5).toFloat()
            else -> 0.22f + 0.12f * ((sin(phase.toDouble()) + 1.0) * 0.5).toFloat()
        }
        smoothedEnergy += (target - smoothedEnergy) * 0.25f
        liveAudioEnergy *= 0.88f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startVisualizerIfPermitted()
        if (!animator.isRunning) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        stopVisualizer()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && this.visibility == VISIBLE) {
            if (visualizer == null) startVisualizerIfPermitted()
            if (!animator.isRunning) animator.start()
        } else {
            animator.cancel()
            stopVisualizer()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && windowVisibility == VISIBLE && isAttachedToWindow) {
            if (visualizer == null) startVisualizerIfPermitted()
            if (!animator.isRunning) animator.start()
        } else {
            animator.cancel()
            stopVisualizer()
        }
    }

    private fun startVisualizerIfPermitted() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        runCatching {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            v.captureSize = range[0].coerceAtLeast(128)
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(vis: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        if (waveform == null || waveform.isEmpty()) return
                        var sum = 0
                        val step = (waveform.size / 32).coerceAtLeast(1)
                        var count = 0
                        var i = 0
                        while (i < waveform.size) {
                            val amp = kotlin.math.abs((waveform[i].toInt() and 0xFF) - 128)
                            sum += amp
                            count++
                            i += step
                        }
                        if (count > 0) {
                            val norm = ((sum.toFloat() / count) / 46f).coerceIn(0f, 1f)
                            if (norm > liveAudioEnergy) liveAudioEnergy = norm
                        }
                    }

                    override fun onFftDataCapture(vis: Visualizer?, fft: ByteArray?, samplingRate: Int) {}
                },
                (Visualizer.getMaxCaptureRate() / 2).coerceAtLeast(10_000),
                true,
                false,
            )
            v.enabled = true
            visualizer = v
        }
    }

    private fun stopVisualizer() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
    }

    // ---- cached drawing state: nothing is allocated per frame any more ----
    private var cachedW = 0f
    private var cachedH = 0f
    private var cachedAccent = 0
    private var sweep: SweepGradient? = null
    private var orbitSweep: SweepGradient? = null
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var gTop: LinearGradient? = null
    private var gBottom: LinearGradient? = null
    private var gLeft: LinearGradient? = null
    private var gRight: LinearGradient? = null

    // Settings are re-read at most once a second instead of 3 SharedPreferences reads per frame.
    private var settingsReadAt = 0L
    private var ambientMode = "rgb"
    private var spreadMult = 1.55f
    private var accentColor = Color.WHITE

    private fun refreshSettingsIfStale() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - settingsReadAt < 1000L && settingsReadAt != 0L) return
        settingsReadAt = now
        ambientMode = AppSettings.ambientMode(context)
        spreadMult = when (AppSettings.ambientSpread(context).coerceIn(1, 3)) {
            1 -> 1.0f
            2 -> 1.55f
            else -> 2.15f
        }
        accentColor = AppSettings.carAccentColor(context)
    }

    private fun rebuildShadersIfNeeded(w: Float, h: Float) {
        if (w == cachedW && h == cachedH && accentColor == cachedAccent && sweep != null) return
        cachedW = w; cachedH = h; cachedAccent = accentColor
        // Opaque colours; the overall strength is applied through Paint.alpha, so the shader
        // never has to be rebuilt when the music energy changes.
        sweep = SweepGradient(
            w / 2f, h / 2f,
            intArrayOf(
                Color.rgb(0, 229, 255),   // Cyan
                Color.rgb(94, 211, 168),  // Mint
                Color.rgb(170, 0, 255),   // Violet
                Color.rgb(255, 64, 129),  // Rose
                Color.rgb(255, 196, 0),   // Amber
                Color.rgb(0, 229, 255),   // Cyan (loop)
            ),
            null,
        )
        orbitSweep = SweepGradient(
            w / 2f, h / 2f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.rgb(0, 229, 255),
                Color.rgb(94, 211, 168),
                Color.rgb(170, 0, 255),
                Color.rgb(255, 64, 129),
                Color.rgb(255, 196, 0),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.42f, 0.54f, 0.65f, 0.76f, 0.86f, 0.94f, 1f),
        )
        val peak = Color.argb(255, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        val mid = Color.argb(102, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        val cols = intArrayOf(peak, mid, Color.TRANSPARENT)
        val pos = floatArrayOf(0f, 0.45f, 1f)
        gTop = LinearGradient(0f, 0f, 0f, REF, cols, pos, Shader.TileMode.CLAMP)
        gBottom = LinearGradient(0f, h, 0f, h - REF, cols, pos, Shader.TileMode.CLAMP)
        gLeft = LinearGradient(0f, 0f, REF, 0f, cols, pos, Shader.TileMode.CLAMP)
        gRight = LinearGradient(w, 0f, w - REF, 0f, cols, pos, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        refreshSettingsIfStale()
        rebuildShadersIfNeeded(w, h)

        val baseDp = (14f + smoothedEnergy * 22f) * spreadMult
        val thick = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, baseDp, resources.displayMetrics)
        val alphaPeak = (55 + smoothedEnergy * 135).toInt().coerceIn(32, 200)

        when (ambientMode) {
            "orbit" -> drawOrbitEdges(canvas, w, h, thick, alphaPeak)
            "rgb" -> drawRgbEdges(canvas, w, h, thick, alphaPeak)
            else -> drawSolidEdges(canvas, w, h, thick, alphaPeak)
        }
    }


    private fun drawOrbitEdges(canvas: Canvas, w: Float, h: Float, thick: Float, alphaPeak: Int) {
        val sg = orbitSweep ?: return
        sweepMatrix.setRotate((phase * 180f / PI).toFloat(), w / 2f, h / 2f)
        sg.setLocalMatrix(sweepMatrix)
        orbitPaint.shader = sg
        val radius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 18f, resources.displayMetrics)

        // Outer soft glow beam
        val outerW = (thick * 0.45f).coerceAtLeast(10f)
        orbitPaint.strokeWidth = outerW
        orbitPaint.alpha = (alphaPeak * 0.45f).toInt().coerceIn(20, 220)
        val ins1 = outerW / 2f
        canvas.drawRoundRect(ins1, ins1, w - ins1, h - ins1, radius, radius, orbitPaint)

        // Inner crisp rotating RGB beam
        val innerW = (thick * 0.16f).coerceAtLeast(4f)
        orbitPaint.strokeWidth = innerW
        orbitPaint.alpha = (alphaPeak * 0.95f).toInt().coerceIn(80, 255)
        val ins2 = innerW / 2f
        canvas.drawRoundRect(ins2, ins2, w - ins2, h - ins2, radius, radius, orbitPaint)
        orbitPaint.shader = null
    }

    private fun drawRgbEdges(canvas: Canvas, w: Float, h: Float, thick: Float, alphaPeak: Int) {
        val sg = sweep ?: return
        sweepMatrix.setRotate((phase * 180f / PI).toFloat(), w / 2f, h / 2f)
        sg.setLocalMatrix(sweepMatrix)
        rgbPaint.shader = sg

        // Stacked bands that all start at the screen edge and get narrower, so the glow is
        // strongest at the edge and fades inward. Each band is inset by half its width: a stroked
        // rect is centred on its path, so without the inset half of every band was off-screen.
        val steps = 3
        rgbPaint.alpha = (alphaPeak * 0.48f).toInt().coerceIn(12, 255)
        for (i in 0 until steps) {
            val bandW = thick * (1f - i * 0.28f)
            rgbPaint.strokeWidth = bandW
            val inset = bandW / 2f
            canvas.drawRect(inset, inset, w - inset, h - inset, rgbPaint)
        }
        rgbPaint.shader = null
    }

    private fun drawSolidEdges(canvas: Canvas, w: Float, h: Float, thick: Float, alphaPeak: Int) {
        val k = thick / REF
        edgePaint.alpha = alphaPeak

        edgePaint.shader = gTop
        canvas.save(); canvas.scale(1f, k); canvas.drawRect(0f, 0f, w, REF, edgePaint); canvas.restore()

        edgePaint.shader = gBottom
        canvas.save(); canvas.translate(0f, h); canvas.scale(1f, k); canvas.translate(0f, -h)
        canvas.drawRect(0f, h - REF, w, h, edgePaint); canvas.restore()

        edgePaint.shader = gLeft
        canvas.save(); canvas.scale(k, 1f); canvas.drawRect(0f, 0f, REF, h, edgePaint); canvas.restore()

        edgePaint.shader = gRight
        canvas.save(); canvas.translate(w, 0f); canvas.scale(k, 1f); canvas.translate(-w, 0f)
        canvas.drawRect(w - REF, 0f, w, h, edgePaint); canvas.restore()

        edgePaint.shader = null
    }

    private companion object {
        /** Reference gradient length in px; the real thickness is applied by scaling the canvas. */
        const val REF = 100f
    }
}
