package app.x3pro.video

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.x3pro.i18n.AppFonts
import app.x3pro.settings.AppSettings
import app.x3pro.tpms.PressureUnit
import app.x3pro.tpms.TpmsAlert
import app.x3pro.tpms.TpmsBleScanner
import app.x3pro.tpms.TpmsReading
import app.x3pro.tpms.TpmsStore
import app.x3pro.tpms.Wheel
import app.x3pro.tpms.alerts
import app.x3pro.tpms.isStale
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * شاشة TPMS على شاشة السيارة: ضغط الإطارات الأربعة من حساسات BLE خارجية.
 * الحساسات تبث فقط؛ الهاتف يستمع ويفك الحزم (انظر حزمة app.x3pro.tpms).
 */
class TpmsCarPresentation(
    context: Context,
    display: Display,
    onExit: () -> Unit,
) : CarScreenPresentation(context, display, onExit) {

    private var content: TpmsContent? = null

    override fun onNavBack(): Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        content = buildTpmsContent(ui).also {
            setContentView(app.x3pro.i18n.AppLanguage.directed(it.root, ui))
        }
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

class TpmsContent(
    val root: View,
    private val onDestroy: () -> Unit,
) {
    fun destroy() = onDestroy()
}

fun buildTpmsContent(context: Context): TpmsContent {
    fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics
    ).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val bg = Color.parseColor("#0B0D0E")
    val mint = AppSettings.carAccentColor(context)
    val textHi = Color.parseColor("#F1F3F4")
    val textLo = Color.parseColor("#9AA0A4")
    val danger = Color.parseColor("#EF4444")
    val warn = Color.parseColor("#F59E0B")

    fun cardBg(stroke: Int, fill: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    fun txt(sizeSp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = if (bold) AppFonts.bold(context) else AppFonts.regular(context)
        includeFontPadding = false
    }

    val store = TpmsStore(context)
    var settings = store.settings()
    var selectedWheel = Wheel.FRONT_LEFT
    val readings = mutableMapOf<Wheel, TpmsReading>()
    Wheel.values().forEach { wheel -> store.lastReading(wheel)?.let { readings[wheel] = it } }
    val discovered = linkedMapOf<String, TpmsReading>()

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(bg)
        setPadding(dp(20), dp(12), dp(20), dp(12))
    }

    val status = txt(13f, textLo)
    val unitBtn = txt(13f, Color.BLACK, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat(); setColor(mint)
        }
    }
    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(txt(22f, textHi, bold = true).apply { text = "ضغط الإطارات TPMS" },
            LinearLayout.LayoutParams(0, wrap, 1f))
        addView(unitBtn, LinearLayout.LayoutParams(wrap, wrap))
    }
    root.addView(header, LinearLayout.LayoutParams(match, wrap))
    root.addView(status, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4) })

    // بطاقات الإطارات الأربعة
    class WheelCard(val wheel: Wheel) {
        val title = txt(14f, textLo, bold = true)
        val pressure = txt(34f, textHi, bold = true)
        val detail = txt(12f, textLo)
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(title)
            addView(pressure, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4) })
            addView(detail, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4) })
        }
    }

    val cards = Wheel.values().associateWith { WheelCard(it) }
    fun wheelRow(left: Wheel, right: Wheel) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(cards.getValue(left).view,
            LinearLayout.LayoutParams(0, wrap, 1f).apply { marginEnd = dp(6) })
        addView(cards.getValue(right).view,
            LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = dp(6) })
    }
    root.addView(wheelRow(Wheel.FRONT_LEFT, Wheel.FRONT_RIGHT),
        LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })
    root.addView(wheelRow(Wheel.REAR_LEFT, Wheel.REAR_RIGHT),
        LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })

    val discoveredTitle = txt(14f, textHi, bold = true).apply {
        text = "حساسات مكتشفة غير مربوطة — اختر إطاراً ثم المس الحساس لربطه"
    }
    val discoveredBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val unbindBtn = txt(13f, textHi, bold = true).apply {
        text = "فك ربط الإطار المحدد"
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = cardBg(Color.argb(110, Color.red(mint), Color.green(mint), Color.blue(mint)))
    }
    root.addView(discoveredTitle,
        LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(14) })
    root.addView(ScrollView(context).apply { addView(discoveredBox) },
        LinearLayout.LayoutParams(match, 0, 1f).apply { topMargin = dp(6) })
    root.addView(unbindBtn, LinearLayout.LayoutParams(wrap, wrap).apply {
        topMargin = dp(8); gravity = Gravity.CENTER_HORIZONTAL
    })

    val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun alertText(alerts: List<TpmsAlert>): String = alerts.joinToString(" • ") {
        when (it) {
            TpmsAlert.LOW_PRESSURE -> "ضغط منخفض"
            TpmsAlert.HIGH_PRESSURE -> "ضغط مرتفع"
            TpmsAlert.HIGH_TEMPERATURE -> "حرارة مرتفعة"
            TpmsAlert.LOW_BATTERY -> "بطارية الحساس ضعيفة"
            TpmsAlert.SENSOR_ALARM -> "إنذار الحساس"
        }
    }

    fun render() {
        unitBtn.text = settings.unit.label
        val bindings = store.bindings()
        val now = System.currentTimeMillis()
        for ((wheel, card) in cards) {
            val reading = readings[wheel]
            val selected = wheel == selectedWheel
            card.title.text = wheel.arabicName + if (selected) "  ●" else ""
            card.title.setTextColor(if (selected) mint else textLo)
            if (reading == null) {
                card.pressure.text = "--"
                card.pressure.setTextColor(textLo)
                card.detail.text = if (bindings[wheel] == null) "لا توجد قراءة — غير مربوط"
                    else "لا توجد قراءة بعد"
                card.view.background = cardBg(
                    if (selected) mint else Color.parseColor("#2A2F33"))
            } else {
                val alerts = reading.alerts(settings)
                val stale = reading.isStale(now, settings)
                card.pressure.text =
                    "${settings.unit.format(reading.pressureKpa)} ${settings.unit.label}"
                card.pressure.setTextColor(
                    when {
                        alerts.isNotEmpty() -> danger
                        stale -> textLo
                        else -> textHi
                    }
                )
                val battery = when {
                    reading.batteryVolts != null -> "بطارية %.1fV".format(reading.batteryVolts)
                    reading.batteryPercent != null -> "بطارية ${reading.batteryPercent}%"
                    else -> ""
                }
                card.detail.text = buildString {
                    append("%.0f°C".format(reading.temperatureC))
                    if (battery.isNotEmpty()) append(" • $battery")
                    append(" • آخر قراءة ${timeFmt.format(Date(reading.timestampMs))}")
                    if (alerts.isNotEmpty()) append("\n⚠ ${alertText(alerts)}")
                }
                card.detail.setTextColor(if (alerts.isNotEmpty()) warn else textLo)
                card.view.background = cardBg(
                    when {
                        alerts.isNotEmpty() -> danger
                        selected -> mint
                        else -> Color.parseColor("#2A2F33")
                    }
                )
            }
            card.view.setOnClickListener {
                selectedWheel = wheel
                render()
            }
        }

        discoveredBox.removeAllViews()
        val unbound = discovered.values.filter { store.wheelOf(it.sensorId) == null }
        if (unbound.isEmpty()) {
            discoveredBox.addView(txt(13f, textLo).apply {
                text = "لا حساسات جديدة في المدى. الحساسات ترسل كل بضع دقائق، " +
                    "وعند تغيّر الضغط أو بدء القيادة."
            })
        } else {
            for (reading in unbound) {
                discoveredBox.addView(txt(14f, textHi).apply {
                    text = "${reading.family.displayName}  ${reading.sensorId}  •  " +
                        "${settings.unit.format(reading.pressureKpa)} ${settings.unit.label}  •  " +
                        "%.0f°C".format(reading.temperatureC)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = cardBg(Color.parseColor("#2A2F33"))
                    setOnClickListener {
                        store.bind(selectedWheel, reading.sensorId)
                        readings[selectedWheel] = reading
                        store.saveReading(selectedWheel, reading)
                        status.text = "رُبط الحساس بـ${selectedWheel.arabicName}"
                        render()
                    }
                }, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(6) })
            }
        }
    }

    unitBtn.setOnClickListener {
        val next = when (settings.unit) {
            PressureUnit.BAR -> PressureUnit.PSI
            PressureUnit.PSI -> PressureUnit.KPA
            PressureUnit.KPA -> PressureUnit.BAR
        }
        settings = settings.copy(unit = next)
        store.saveSettings(settings)
        render()
    }
    unbindBtn.setOnClickListener {
        store.unbind(selectedWheel)
        readings.remove(selectedWheel)
        status.text = "فُك ربط ${selectedWheel.arabicName}"
        render()
    }

    val scanner = TpmsBleScanner(
        context,
        onReading = { reading ->
            discovered[reading.sensorId] = reading
            val wheel = store.wheelOf(reading.sensorId) ?: reading.suggestedWheel
                ?.takeIf { store.bindings()[it] == null }
                ?.also { store.bind(it, reading.sensorId) }
            if (wheel != null) {
                readings[wheel] = reading
                store.saveReading(wheel, reading)
            }
            status.text = "يستمع لحساسات BLE… آخر إشارة ${timeFmt.format(Date())}"
            render()
        },
        onError = { message -> status.text = message }
    )

    status.text = if (scanner.missingPermissions().isNotEmpty()) {
        "يحتاج إذن البلوتوث: امنحه من الهاتف ثم عد إلى هذه الشاشة"
    } else {
        "يستمع لحساسات BLE الخارجية…"
    }
    render()
    scanner.start()

    return TpmsContent(root) { scanner.stop() }
}
