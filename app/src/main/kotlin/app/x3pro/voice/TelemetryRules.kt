package app.x3pro.voice

import java.util.Locale

/**
 * Pure rules + Arabic sentences for the car-data voice answers and proactive alerts.
 * No Android dependency: unit-tested, and reused by [CarTelemetryStore].
 */
object TelemetryRules {

    const val COOLANT_ALERT_C = 105
    const val BATTERY_ALERT_V = 11.6
    const val ALERT_COOLDOWN_MS = 5 * 60_000L

    val prayerNames: Map<String, String> = mapOf(
        "fajr" to "الفجر", "dhuhr" to "الظهر", "asr" to "العصر", "maghrib" to "المغرب", "isha" to "العشاء",
    )
    private val prayerOrder = listOf("fajr", "dhuhr", "asr", "maghrib", "isha")

    data class NextPrayer(val key: String, val name: String, val time: String, val minutesLeft: Int)

    /** Same rule as the car's prayer screen: first prayer strictly after now, else tomorrow's Fajr. */
    fun nextPrayer(minutes: Map<String, Int>, nowMin: Int): NextPrayer? {
        var key: String? = null
        var best = Int.MAX_VALUE
        for (k in prayerOrder) {
            val m = minutes[k] ?: continue
            if (m in (nowMin + 1)..best) { best = m; key = k }
        }
        if (key != null) return NextPrayer(key, prayerNames.getValue(key), clock(best), best - nowMin)
        val fajr = minutes["fajr"] ?: return null
        return NextPrayer("fajr", prayerNames.getValue("fajr"), clock(fajr), (1440 - nowMin) + fajr)
    }

    private fun clock(totalMin: Int) = String.format(Locale.US, "%02d:%02d", (totalMin / 60) % 24, totalMin % 60)

    fun remainingPhrase(min: Int): String {
        val h = min / 60
        val m = min % 60
        return when {
            min <= 1 -> "أقل من دقيقة"
            h == 0 -> "$m دقيقة"
            m == 0 -> "$h ساعة"
            else -> "$h ساعة و$m دقيقة"
        }
    }

    fun prayerSentence(p: NextPrayer?): String =
        if (p == null) "لم يتم ضبط مدينة مواقيت الصلاة. اضبطها من الإعدادات."
        else "الصلاة القادمة ${p.name} الساعة ${p.time}، بعد ${remainingPhrase(p.minutesLeft)}."

    /** "12.4V" / "12.4 V" / "12,4" -> 12.4 */
    fun parseVoltage(s: String?): Double? {
        if (s.isNullOrBlank()) return null
        val m = Regex("(\\d{1,2}(?:[.,]\\d{1,2})?)").find(s) ?: return null
        return m.groupValues[1].replace(',', '.').toDoubleOrNull()
    }

    fun weatherSentence(place: String?, condition: String, temp: Int, feelsLike: Int, high: Int, low: Int, windKmh: Int): String {
        val where = if (place.isNullOrBlank()) "" else " في $place"
        val cond = if (condition.isBlank()) "" else "$condition، "
        val feels = if (feelsLike != temp) "، ويبدو كأنها $feelsLike" else ""
        return "الطقس الآن$where: ${cond}الحرارة $temp درجة مئوية$feels. العظمى $high والصغرى $low، والرياح $windKmh كيلومتر في الساعة."
    }

    private fun volts(v: Double) = String.format(Locale.US, "%.1f", v)

    const val NO_OBD =
        "بيانات السيارة غير متاحة الآن. افتح شاشة القراءات وتأكد من اتصال جهاز OBD."

    fun engineTempSentence(coolantC: Int?): String = when {
        coolantC == null -> NO_OBD
        coolantC >= COOLANT_ALERT_C -> "حرارة المحرك $coolantC درجة مئوية، وهي مرتفعة. أوقف السيارة في مكان آمن."
        else -> "حرارة المحرك $coolantC درجة مئوية، وهي طبيعية."
    }

    fun batterySentence(v: Double?): String = when {
        v == null -> NO_OBD
        v < BATTERY_ALERT_V -> "جهد البطارية ${volts(v)} فولت، وهو منخفض. تحقق من نظام الشحن."
        else -> "جهد البطارية ${volts(v)} فولت، وهو جيد."
    }

    fun carStatusSentence(speedKmh: Int?, rpm: Int?, coolantC: Int?, batteryV: Double?, loadPct: Int?, dtcCount: Int): String {
        if (speedKmh == null && rpm == null && coolantC == null && batteryV == null) return NO_OBD
        val parts = mutableListOf<String>()
        speedKmh?.let { parts += "السرعة $it كيلومتر في الساعة" }
        rpm?.let { parts += "دوران المحرك $it" }
        coolantC?.let { parts += "حرارة المحرك $it درجة" }
        batteryV?.let { parts += "جهد البطارية ${volts(it)} فولت" }
        loadPct?.let { parts += "حمل المحرك $it بالمئة" }
        val faults = if (dtcCount == 0) "لا توجد أعطال مسجلة" else "يوجد $dtcCount عطل مسجل"
        return "حالة السيارة: " + parts.joinToString("، ") + ". " + faults + "."
    }

    enum class AlertType { COOLANT, BATTERY }
    data class Alert(val type: AlertType, val text: String)

    /**
     * Proactive alerts: coolant >= 105 C or battery < 11.6 V.
     *  - needs 2 consecutive bad samples (one noisy OBD read must not shout at the driver);
     *  - 5 minutes cooldown PER alert type (a battery alert is not hidden by a coolant alert);
     *  - battery is ignored while cranking (rpm 1..600), when the voltage legitimately dips.
     * [check] never consumes the cooldown: call [consume] only if the alert was really spoken.
     */
    class AlertTracker(private val clock: () -> Long = { System.currentTimeMillis() }) {
        private val lastSpoken = HashMap<AlertType, Long>()
        private var coolantBad = 0
        private var batteryBad = 0

        fun check(coolantC: Int?, batteryV: Double?, rpm: Int?): Alert? {
            coolantBad = if (coolantC != null && coolantC >= COOLANT_ALERT_C) coolantBad + 1 else 0
            val cranking = rpm != null && rpm in 1..600
            batteryBad = if (batteryV != null && batteryV < BATTERY_ALERT_V && !cranking) batteryBad + 1 else 0
            val now = clock()
            if (coolantBad >= 2 && ready(AlertType.COOLANT, now)) {
                return Alert(AlertType.COOLANT, "تنبيه: حرارة المحرك مرتفعة، $coolantC درجة مئوية. أوقف السيارة في مكان آمن وأطفئ المحرك.")
            }
            if (batteryBad >= 2 && ready(AlertType.BATTERY, now) && batteryV != null) {
                return Alert(AlertType.BATTERY, "تنبيه: جهد البطارية منخفض، ${volts(batteryV)} فولت. تحقق من نظام الشحن.")
            }
            return null
        }

        fun consume(a: Alert) { lastSpoken[a.type] = clock() }

        private fun ready(t: AlertType, now: Long): Boolean {
            val last = lastSpoken[t] ?: return true
            return now - last >= ALERT_COOLDOWN_MS
        }
    }
}
