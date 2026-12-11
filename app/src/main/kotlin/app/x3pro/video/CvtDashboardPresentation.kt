package app.x3pro.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.x3pro.i18n.AppFonts
import app.x3pro.obd.ObdClient
import app.x3pro.obd.ObdSnapshot
import app.x3pro.settings.AppSettings
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class CvtDashboardPresentation(
    context: Context,
    display: Display,
    private val onExit: () -> Unit,
) : CarScreenPresentation(context, display, onExit) {

    private var content: CvtDashboardContent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        val built = buildCvtDashboardContent(ui, onExit)
        content = built
        setContentView(app.x3pro.i18n.AppLanguage.directed(built.root, ui))
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

class CvtDashboardContent(val root: View, private val onDestroy: () -> Unit) {
    fun destroy() = onDestroy()
}

@SuppressLint("MissingPermission")
fun buildCvtDashboardContent(context: Context, onExit: () -> Unit): CvtDashboardContent {
    val d = context.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    val accent = AppSettings.carAccentColor(context)
    val bg = AppSettings.carBgColor(context)
    val cardBg = Color.parseColor("#13181D")
    val cardStroke = Color.parseColor("#27313B")
    val textHi = Color.WHITE
    val textLo = Color.parseColor("#94A3B8")

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(bg)
        setPadding(dp(20), dp(14), dp(20), dp(14))
    }

    // ===== Top 5-box telemetry strip (matches sketch top row) =====
    fun topBox(title: String): Pair<LinearLayout, TextView> {
        val valueTv = TextView(context).apply {
            text = "--"
            setTextColor(textHi)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = AppFonts.bold(context)
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(cardBg)
                setStroke(dp(1), cardStroke)
            }
            addView(TextView(context).apply {
                text = title
                setTextColor(textLo)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = AppFonts.bold(context)
                gravity = Gravity.CENTER
                maxLines = 1
            })
            addView(valueTv, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(2) })
        }
        return box to valueTv
    }

    val (rpmBox, rpmVal) = topBox("RPM المحرك")
    val (coolBox, coolVal) = topBox("حرارة المحرك")
    val (loadBox, loadVal) = topBox("حمل الدعسة")
    val (voltBox, voltVal) = topBox("البطارية")
    val (srcBox, srcVal) = topBox("المصدر")

    val topStrip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        listOf(rpmBox, coolBox, loadBox, voltBox, srcBox).forEachIndexed { idx, b ->
            addView(b, LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                if (idx > 0) marginStart = dp(10)
            })
        }
    }
    root.addView(topStrip, LinearLayout.LayoutParams(match, wrap))

    // ===== Main body: Left (PRND + G.R box) + Center/Right (Big Speedometer Arc) =====
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    // Left column: PRND segmented CVT bar + G.R (Gear Ratio / Simulated Speed) box
    val leftCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    val gearLabels = listOf("P", "R", "N", "D", "S")
    var selectedGear = "D"
    val gearViews = mutableMapOf<String, TextView>()

    fun refreshGearStrip() {
        gearViews.forEach { (g, tv) ->
            val active = g == selectedGear
            tv.setTextColor(if (active) Color.BLACK else textHi)
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (active) accent else Color.parseColor("#1D252C"))
                setStroke(dp(1), if (active) accent else cardStroke)
            }
        }
    }

    val gearStrip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(cardBg)
            setStroke(dp(1), cardStroke)
        }
        gearLabels.forEachIndexed { idx, g ->
            val tv = TextView(context).apply {
                text = g
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = AppFonts.bold(context)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                CarMotion.attachPressMotion(this, accent)
                setOnClickListener {
                    selectedGear = g
                    refreshGearStrip()
                }
            }
            gearViews[g] = tv
            addView(tv, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
    }
    refreshGearStrip()
    leftCol.addView(gearStrip, LinearLayout.LayoutParams(match, wrap))

    // G.R / CVT Ratio card (matches sketch's "G.R" box with key/gear indicator)
    val grTitleTv = TextView(context).apply {
        text = "G.R · نسبة CVT"
        setTextColor(textLo)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = AppFonts.bold(context)
    }
    val grValueTv = TextView(context).apply {
        text = "D1"
        setTextColor(accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
        typeface = AppFonts.bold(context)
        fontFeatureSettings = "tnum"
        gravity = Gravity.CENTER
    }
    val grSubTv = TextView(context).apply {
        text = "Livan X3 Pro CVT"
        setTextColor(textLo)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = AppFonts.regular(context)
        gravity = Gravity.CENTER
    }
    val grCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(cardBg)
            setStroke(dp(1), cardStroke)
        }
        addView(grTitleTv)
        addView(grValueTv, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4) })
        addView(grSubTv, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4) })
    }
    leftCol.addView(grCard, LinearLayout.LayoutParams(match, 0, 1f).apply { topMargin = dp(12) })

    // Bottom-left / corner status + Back button
    val backBtn = TextView(context).apply {
        text = "✕ رجوع للرئيسية"
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = AppFonts.bold(context)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.parseColor("#242C35"))
            setStroke(dp(1), Color.parseColor("#3B4754"))
        }
        isClickable = true
        isFocusable = true
        CarMotion.attachPressMotion(this, accent)
        setOnClickListener { onExit() }
    }
    leftCol.addView(backBtn, LinearLayout.LayoutParams(match, dp(50)).apply { topMargin = dp(12) })

    body.addView(leftCol, LinearLayout.LayoutParams(dp(290), match).apply { marginEnd = dp(18) })

    // Center/Right Hero: Giant Curved Speedometer Arc
    val speedArcView = CvtSpeedArcView(context, accent)
    val gaugeWrap = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Color.parseColor("#0E1318"))
            setStroke(dp(1), cardStroke)
        }
        addView(speedArcView, FrameLayout.LayoutParams(match, match))
    }
    body.addView(gaugeWrap, LinearLayout.LayoutParams(0, match, 1f))

    root.addView(body, LinearLayout.LayoutParams(match, 0, 1f).apply { topMargin = dp(12) })

    // ===== Data wiring: OBD-II primary + GPS speed fallback =====
    var latestObd = ObdSnapshot()
    var gpsSpeedKmh: Int? = null

    fun computeCvtRatioLabel(speed: Int?, rpm: Int?): String {
        if (selectedGear == "P" || selectedGear == "R" || selectedGear == "N") return selectedGear
        val s = speed ?: 0
        if (s <= 2) return "${selectedGear}0"
        val r = rpm ?: 0
        if (r > 300) {
            val ratio = s.toFloat() / (r / 1000f)
            val sim = when {
                ratio < 14f -> 1
                ratio < 21f -> 2
                ratio < 28f -> 3
                ratio < 36f -> 4
                ratio < 45f -> 5
                ratio < 56f -> 6
                else -> 7
            }
            return "$selectedGear$sim"
        }
        val est = when {
            s < 20 -> 1
            s < 38 -> 2
            s < 58 -> 3
            s < 80 -> 4
            s < 105 -> 5
            else -> 6
        }
        return "$selectedGear$est"
    }

    fun refreshUi() {
        val activeSpeed = if (latestObd.connected && latestObd.speedKmh != null) latestObd.speedKmh else gpsSpeedKmh
        val displaySpeed = (activeSpeed ?: 0).coerceIn(0, 220)
        speedArcView.setSpeed(displaySpeed, latestObd.rpm)

        rpmVal.text = latestObd.rpm?.toString() ?: "--"
        coolVal.text = latestObd.coolantC?.let { "$it°C" } ?: "--"
        loadVal.text = latestObd.loadPct?.let { "$it%" } ?: "--"
        voltVal.text = latestObd.batteryV ?: "--"
        srcVal.text = when {
            latestObd.connected -> "OBD-II"
            gpsSpeedKmh != null -> "GPS"
            else -> "جاهز"
        }
        srcVal.setTextColor(
            when {
                latestObd.connected -> Color.parseColor("#22C55E")
                gpsSpeedKmh != null -> accent
                else -> textLo
            }
        )
        grValueTv.text = computeCvtRatioLabel(activeSpeed, latestObd.rpm)
        grSubTv.text = if (latestObd.connected) "قراءة مباشرة (ELM327)" else "وضع Livan X3 Pro CVT"
    }

    val obd = ObdClient(context, AppSettings.obdAddress(context)) { snap ->
        latestObd = snap
        refreshUi()
    }
    obd.start()

    val locMgr = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    val locListener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            gpsSpeedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).roundToInt() else 0
            refreshUi()
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }
    val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (hasLoc && locMgr != null) {
        runCatching {
            locMgr.requestLocationUpdates(LocationManager.GPS_PROVIDER, 450L, 0f, locListener, Looper.getMainLooper())
        }
    }

    refreshUi()

    val frame = FrameLayout(context).apply { setBackgroundColor(bg) }
    frame.addView(root, FrameLayout.LayoutParams(match, match))
    return CvtDashboardContent(frame) {
        obd.stop()
        runCatching { locMgr?.removeUpdates(locListener) }
    }
}

private class CvtSpeedArcView(
    context: Context,
    private val accent: Int,
) : View(context) {

    private var speed = 0
    private var rpm: Int? = null
    private val maxSpeed = 220f
    private val startAngle = 145f
    private val sweepAngle = 250f

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#1E293B")
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = accent
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#64748B")
    }
    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val speedTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }
    private val unitTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EF4444")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()

    fun setSpeed(kmh: Int, curRpm: Int?) {
        speed = kmh.coerceIn(0, 220)
        rpm = curRpm
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.54f
        val radius = minOf(w, h) * 0.40f
        val strokeW = radius * 0.10f

        trackPaint.strokeWidth = strokeW
        progressPaint.strokeWidth = strokeW
        needlePaint.strokeWidth = strokeW * 0.30f

        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(arcRect, startAngle, sweepAngle, false, trackPaint)

        val frac = (speed / maxSpeed).coerceIn(0f, 1f)
        if (frac > 0.002f) {
            progressPaint.shader = LinearGradient(
                cx - radius, cy, cx + radius, cy,
                intArrayOf(accent, Color.parseColor("#38BDF8"), Color.parseColor("#F59E0B")),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawArc(arcRect, startAngle, sweepAngle * frac, false, progressPaint)
        }

        // Tick marks (0..220 step 10, major every 20)
        val outerR = radius - strokeW * 0.72f
        val labelR = outerR - radius * 0.16f
        numPaint.textSize = radius * 0.10f
        tickPaint.strokeWidth = radius * 0.014f
        majorTickPaint.strokeWidth = radius * 0.024f

        for (v in 0..220 step 10) {
            val deg = startAngle + (v / maxSpeed) * sweepAngle
            val rad = Math.toRadians(deg.toDouble())
            val isMajor = v % 20 == 0
            val innerR = outerR - (if (isMajor) radius * 0.085f else radius * 0.045f)
            val x1 = cx + (cos(rad) * innerR).toFloat()
            val y1 = cy + (sin(rad) * innerR).toFloat()
            val x2 = cx + (cos(rad) * outerR).toFloat()
            val y2 = cy + (sin(rad) * outerR).toFloat()
            canvas.drawLine(x1, y1, x2, y2, if (isMajor) majorTickPaint else tickPaint)
            if (isMajor) {
                val lx = cx + (cos(rad) * labelR).toFloat()
                val ly = cy + (sin(rad) * labelR).toFloat() + numPaint.textSize * 0.35f
                canvas.drawText(v.toString(), lx, ly, numPaint)
            }
        }

        // Needle pointer
        val needleDeg = startAngle + frac * sweepAngle
        val needleRad = Math.toRadians(needleDeg.toDouble())
        val nStart = radius * 0.42f
        val nEnd = outerR - radius * 0.03f
        canvas.drawLine(
            cx + (cos(needleRad) * nStart).toFloat(),
            cy + (sin(needleRad) * nStart).toFloat(),
            cx + (cos(needleRad) * nEnd).toFloat(),
            cy + (sin(needleRad) * nEnd).toFloat(),
            needlePaint,
        )

        // Giant digital speed in the center
        speedTextPaint.textSize = radius * 0.48f
        canvas.drawText(speed.toString(), cx, cy + speedTextPaint.textSize * 0.32f, speedTextPaint)

        unitTextPaint.textSize = radius * 0.12f
        canvas.drawText("كم/س · km/h", cx, cy + speedTextPaint.textSize * 0.56f, unitTextPaint)
    }
}
