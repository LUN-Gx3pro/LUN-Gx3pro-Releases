package app.x3pro.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.obd.ObdClient
import app.x3pro.obd.DtcScanState
import app.x3pro.obd.ObdSnapshot
import app.x3pro.settings.AppSettings

class ReadingsCarPresentation(
    context: Context,
    display: Display,
    onExit: () -> Unit,
) : CarScreenPresentation(context, display, onExit) {

    private var content: ReadingsContent? = null

    override fun onNavBack(): Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val context = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        content = buildReadingsContent(context).also {
            setContentView(app.x3pro.i18n.AppLanguage.directed(it.root, context))
        }
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

class ReadingsContent(
    val root: View,
    private val onDestroy: () -> Unit,
) {
    fun destroy() = onDestroy()
}

fun buildReadingsContent(context: Context): ReadingsContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val bg = Color.parseColor("#0B0D0E")
    val mint = AppSettings.carAccentColor(context)
    val trStroke = Color.argb(110, Color.red(mint), Color.green(mint), Color.blue(mint))
    val textHi = Color.parseColor("#F1F3F4")
    val textLo = Color.parseColor("#9AA0A4")
    val warnOrange = Color.parseColor("#FF7A59")

    fun cardBg(radius: Int = 20, strokeColor: Int = trStroke, fillColor: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fillColor)
        setStroke(dp(1), strokeColor)
    }

    fun txt(sizeSp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = if (bold) AppFonts.bold(context) else AppFonts.regular(context)
        includeFontPadding = false
    }

    val frame = FrameLayout(context).apply { setBackgroundColor(bg) }
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(12), dp(20), dp(12))
    }

    // Reusable live widgets (detached & re-attached cleanly on layout customization)
    val speedGauge = SpeedGauge(context)
    val rpmGauge = RpmGauge(context)

    val carStatusLabel = txt(13f, mint, bold = true).apply {
        text = "جميع الأبواب مغلقة (تجريبي)"
        gravity = Gravity.CENTER
    }
    val carHintLabel = txt(11f, textLo).apply {
        text = "اضغط على أي باب أو الصندوق للتجربة"
        gravity = Gravity.CENTER
    }
    val carDoorsView = CarDoorsEffectView(context) { doorState ->
        carStatusLabel.text = doorState.summaryArabic() + " (تجريبي)"
        carStatusLabel.setTextColor(if (doorState.anyOpen()) warnOrange else mint)
    }
    val carMonitorCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = cardBg(22)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(txt(13f, textLo, bold = true).apply {
            text = "حالة الهيكل والأبواب (تجريبي)"
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(match, wrap))
        addView(carDoorsView, LinearLayout.LayoutParams(match, 0, 1f).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })
        addView(carStatusLabel, LinearLayout.LayoutParams(match, wrap))
        addView(carHintLabel, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(2) })
    }

    val coolantVal = txt(28f, mint, bold = true).apply { text = "-- °C" }
    val batteryVal = txt(28f, mint, bold = true).apply { text = "-- V" }
    val loadVal = txt(28f, mint, bold = true).apply { text = "-- %" }
    val tireVal = txt(16f, textHi, bold = true).apply { text = AppSettings.tirePsi(context) }
    val dtcVal = txt(15f, textHi, bold = true).apply { text = context.getString(R.string.car_readings_dtc_not_scanned) }

    fun metricCard(labelText: String, valueView: TextView) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = cardBg(18)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(txt(13f, textLo).apply {
            text = labelText
            gravity = Gravity.CENTER
        })
        addView(valueView, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(6) })
    }

    fun gaugeCard(view: View) = FrameLayout(context).apply {
        background = cardBg(22)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        addView(view, FrameLayout.LayoutParams(match, match))
    }

    var obd: ObdClient? = null
    lateinit var diagOverlay: FrameLayout

    val scanBtn = txt(13f, Color.BLACK, bold = true).apply {
        text = context.getString(R.string.car_readings_scan_dtc)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        minimumHeight = dp(44); gravity = Gravity.CENTER
        background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(mint) }
        setOnClickListener { obd?.scanFaults() }
    }
    val clearBtn = txt(13f, textHi, bold = true).apply {
        text = context.getString(R.string.car_readings_clear_dtc)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        minimumHeight = dp(44); gravity = Gravity.CENTER
        background = cardBg(10, mint)
        setOnClickListener { obd?.clearFaults() }
    }
    val advDiagBtn = txt(13f, mint, bold = true).apply {
        text = "التشخيص المتقدم"
        setPadding(dp(12), dp(8), dp(12), dp(8))
        minimumHeight = dp(44); gravity = Gravity.CENTER
        background = cardBg(10, mint, Color.parseColor("#131C1A"))
        setOnClickListener { diagOverlay.visibility = View.VISIBLE }
    }
    val dtcCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        background = cardBg(18)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(txt(12f, textLo).apply { text = context.getString(R.string.car_readings_dtc_title) })
        addView(dtcVal, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4); bottomMargin = dp(8) })
        val btns = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            addView(scanBtn, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(6) })
            addView(clearBtn, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(6) })
            addView(advDiagBtn, LinearLayout.LayoutParams(wrap, wrap))
        }
        addView(btns, LinearLayout.LayoutParams(match, wrap))
    }

    val speedCard = gaugeCard(speedGauge)
    val rpmCard = gaugeCard(rpmGauge)
    val coolantCard = metricCard(context.getString(R.string.car_readings_coolant), coolantVal)
    val batteryCard = metricCard(context.getString(R.string.car_readings_battery), batteryVal)
    val loadCard = metricCard(context.getString(R.string.car_readings_load), loadVal)
    val tireCard = metricCard(context.getString(R.string.car_readings_tires), tireVal)

    val body = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
    }

    fun detachFromParent(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
    }

    fun buildEqualGrid(items: List<View>): View {
        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (items.isEmpty()) return grid
        val cols = when {
            items.size <= 2 -> items.size
            items.size <= 4 -> 2
            else -> 2
        }
        val rows = (items.size + cols - 1) / cols
        var idx = 0
        for (r in 0 until rows) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                if (idx >= items.size) break
                val item = items[idx++]
                detachFromParent(item)
                val lp = LinearLayout.LayoutParams(0, match, 1f).apply {
                    if (c > 0) marginStart = dp(10)
                }
                row.addView(item, lp)
            }
            grid.addView(row, LinearLayout.LayoutParams(match, 0, 1f).apply {
                if (r > 0) topMargin = dp(10)
            })
        }
        return grid
    }

    fun rebuildBodyLayout() {
        body.removeAllViews()
        detachFromParent(carMonitorCard)

        val showCar = AppSettings.readingsShow(context, "car")
        val enabled = buildList<View> {
            if (AppSettings.readingsShow(context, "speed")) add(speedCard)
            if (AppSettings.readingsShow(context, "rpm")) add(rpmCard)
            if (AppSettings.readingsShow(context, "coolant")) add(coolantCard)
            if (AppSettings.readingsShow(context, "battery")) add(batteryCard)
            if (AppSettings.readingsShow(context, "load")) add(loadCard)
            if (AppSettings.readingsShow(context, "tires")) add(tireCard)
            if (AppSettings.readingsShow(context, "dtc")) add(dtcCard)
        }

        when {
            showCar && enabled.isEmpty() -> {
                body.addView(carMonitorCard, LinearLayout.LayoutParams(match, match))
            }
            showCar -> {
                // Car & Doors takes exactly half the screen (~50%), other enabled items split the remaining 50% equally
                body.addView(carMonitorCard, LinearLayout.LayoutParams(0, match, 1f).apply { marginEnd = dp(12) })
                body.addView(buildEqualGrid(enabled), LinearLayout.LayoutParams(0, match, 1f))
            }
            enabled.isNotEmpty() -> {
                body.addView(buildEqualGrid(enabled), LinearLayout.LayoutParams(match, match))
            }
            else -> {
                body.addView(txt(18f, textLo, bold = true).apply {
                    text = "لا توجد قراءات مفعّلة — اضغط على «تخصيص القراءات» لاختيار العناصر."
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(match, match))
            }
        }
    }

    // In-screen Readings Customization Bar (toggle visibility of each card)
    val toggleItems = listOf(
        "car" to "السيارة والأبواب",
        "speed" to "السرعة",
        "rpm" to "دورات المحرك",
        "coolant" to "الحرارة",
        "battery" to "البطارية",
        "load" to "حمل المحرك",
        "tires" to "الإطارات",
        "dtc" to "الأعطال والتشخيص",
    )
    val settingsStrip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = cardBg(16, mint, Color.parseColor("#13181C"))
        visibility = View.GONE
    }
    for ((key, labelStr) in toggleItems) {
        val chip = txt(14f, textHi, bold = true).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minimumHeight = dp(48)
            gravity = Gravity.CENTER
            isClickable = true
        }
        fun styleChip() {
            val active = AppSettings.readingsShow(context, key)
            chip.text = (if (active) "✓ " else "✕ ") + labelStr
            chip.setTextColor(if (active) Color.BLACK else textLo)
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (active) mint else Color.parseColor("#1D2328"))
            }
        }
        styleChip()
        chip.setOnClickListener {
            AppSettings.setReadingsShow(context, key, !AppSettings.readingsShow(context, key))
            styleChip()
            rebuildBodyLayout()
        }
        settingsStrip.addView(chip, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(8) })
    }

    // Declared BEFORE customizeBtn: Kotlin locals can't be referenced above their declaration.
    settingsStrip.visibility = View.VISIBLE
    val settingsScroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
        addView(settingsStrip, ViewGroup.LayoutParams(wrap, wrap))
    }

    val customizeBtn = txt(14f, mint, bold = true).apply {
        minimumHeight = dp(48)
        gravity = Gravity.CENTER
        text = "⚙ تخصيص القراءات"
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = cardBg(12, mint, Color.parseColor("#131C1A"))
        isClickable = true
        setOnClickListener {
            settingsScroller.visibility = if (settingsScroller.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
    }

    // Header
    val statusView = txt(15f, mint, bold = true)
    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(txt(21f, textHi, bold = true).apply { text = context.getString(R.string.car_readings_header) })
        addView(statusView, LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = dp(16) })
        addView(customizeBtn, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(14) })
        addView(TextClock(context).apply {
            format12Hour = "hh:mm"
            format24Hour = "HH:mm"
            setTextColor(textLo)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = AppFonts.bold(context)
        })
    }
    root.addView(header, LinearLayout.LayoutParams(match, wrap))
    root.addView(settingsScroller, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
    root.addView(body, LinearLayout.LayoutParams(match, 0, 1f).apply { topMargin = dp(10) })

    rebuildBodyLayout()

    // Advanced Diagnostics Overlay
    var latestDiagReport = ""
    val diagStatusTv = txt(13f, mint, bold = true).apply {
        text = "وضع الفحص الآمن (للقراءة فقط) — جاهز"
    }
    val diagLogTv = TextView(context).apply {
        setTextColor(Color.parseColor("#D8E2E6"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.MONOSPACE
        text = "اضغط على «بدء الفحص» لقراءة هوية المحول والبروتوكول ووحدات ECU/BCM المتاحة وحفظ التقرير."
    }
    val diagScroll = ScrollView(context).apply {
        background = cardBg(14, Color.parseColor("#2A3136"), Color.parseColor("#111417"))
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(diagLogTv, ViewGroup.LayoutParams(match, wrap))
    }

    fun startDiagScan() {
        diagStatusTv.text = "جاري فحص وحدات السيارة (ELM327 / BCM)..."
        diagStatusTv.setTextColor(mint)
        obd?.runAdvancedDiagnostics(
            onProgress = { partial ->
                latestDiagReport = partial
                diagLogTv.text = partial
            },
            onComplete = { finalReport, savedFile ->
                latestDiagReport = finalReport
                diagLogTv.text = finalReport
                diagStatusTv.text = if (savedFile != null) {
                    "اكتمل الفحص وحُفظ التقرير: diagnostics/obd_bcm_report.txt"
                } else {
                    "اكتمل الفحص"
                }
            },
        )
    }

    val diagRunBtn = txt(14f, Color.BLACK, bold = true).apply {
        text = "بدء الفحص"
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(mint) }
        setOnClickListener { startDiagScan() }
    }
    val diagCopyBtn = txt(14f, textHi, bold = true).apply {
        text = "نسخ التقرير"
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = cardBg(12, mint)
        setOnClickListener {
            if (latestDiagReport.isNotBlank()) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("LUN OBD Diagnostics", latestDiagReport))
                diagStatusTv.text = "تم نسخ التقرير إلى الحافظة"
            }
        }
    }
    val diagCloseBtn = txt(14f, textHi, bold = true).apply {
        text = "إغلاق"
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = cardBg(12, Color.parseColor("#5F6368"))
        setOnClickListener { diagOverlay.visibility = View.GONE }
    }

    val diagCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg(22, mint, Color.parseColor("#16191D"))
        setPadding(dp(20), dp(16), dp(20), dp(16))
        addView(txt(19f, textHi, bold = true).apply { text = "التشخيص المتقدم — Advanced Diagnostics" })
        addView(diagStatusTv, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })
        addView(diagScroll, LinearLayout.LayoutParams(match, 0, 1f).apply {
            topMargin = dp(10)
            bottomMargin = dp(12)
        })
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(diagRunBtn, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(10) })
            addView(diagCopyBtn, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(10) })
            addView(diagCloseBtn, LinearLayout.LayoutParams(wrap, wrap))
        }
        addView(btnRow, LinearLayout.LayoutParams(match, wrap))
    }

    diagOverlay = FrameLayout(context).apply {
        setBackgroundColor(Color.parseColor("#D90B0D0E"))
        setPadding(dp(48), dp(28), dp(48), dp(28))
        visibility = View.GONE
        isClickable = true
        addView(diagCard, FrameLayout.LayoutParams(match, match))
    }

    val canvasWrapper = FitHeightCanvas(context, dp(HOME_DESIGN_HEIGHT_DP)).apply {
        addView(root)
        addView(diagOverlay, FrameLayout.LayoutParams(match, match))
    }
    frame.addView(canvasWrapper, FrameLayout.LayoutParams(match, match))
    addFrameTicker(frame, bg)

    fun render(s: ObdSnapshot) {
        app.x3pro.voice.CarTelemetryStore.updateObd(s)
        statusView.text = when {
            s.connected -> "● " + context.getString(R.string.car_readings_obd_connected)
            s.status == "connecting" -> "● " + context.getString(R.string.car_readings_obd_connecting)
            else -> "● " + context.getString(R.string.car_readings_obd_gps_only)
        }
        statusView.setTextColor(if (s.connected) mint else textLo)
        speedGauge.setObdSpeed(s.speedKmh)
        rpmGauge.setRpm(s.rpm)
        coolantVal.text = s.coolantC?.let { "$it °C" } ?: "-- °C"
        batteryVal.text = s.batteryV ?: "-- V"
        loadVal.text = s.loadPct?.let { "$it %" } ?: "-- %"
        dtcVal.text = when {
            s.dtcs.isNotEmpty() -> s.dtcs.joinToString(" · ")
            s.dtcState == DtcScanState.DONE -> context.getString(R.string.car_readings_dtc_ok)
            s.dtcState == DtcScanState.FAILED -> context.getString(R.string.car_readings_dtc_failed)
            else -> context.getString(R.string.car_readings_dtc_not_scanned)
        }
        dtcVal.setTextColor(when {
            s.dtcs.isNotEmpty() -> Color.parseColor("#FF6B6B")
            s.dtcState == DtcScanState.DONE -> mint
            else -> textHi
        })
    }

    obd = ObdClient(context, AppSettings.obdAddress(context), ::render).also { it.start() }

    return ReadingsContent(frame) {
        obd?.stop()
        obd = null
    }
}
