package app.x3pro.tpms

/** مواضع الإطارات الأربعة. */
enum class Wheel(val arabicName: String) {
    FRONT_LEFT("أمامي أيسر"),
    FRONT_RIGHT("أمامي أيمن"),
    REAR_LEFT("خلفي أيسر"),
    REAR_RIGHT("خلفي أيمن")
}

/** عائلات حساسات BLE الخارجية المدعومة. */
enum class SensorFamily(val displayName: String) {
    PECHAM_BR("Pecham / BR"),
    SYSGRATION("Sysgration"),
    BEKUBEE_HRTPMS("Bekubee / HRTPMS"),
    WICARLINK_LYTPMS("Wicarlink / LYTPMS")
}

/**
 * قراءة واحدة من حساس.
 * الضغط دائماً بالكيلوباسكال kPa والحرارة بالمئوية داخلياً،
 * والتحويل للعرض فقط حتى لا تتراكم أخطاء التقريب.
 */
data class TpmsReading(
    val sensorId: String,
    val family: SensorFamily,
    val pressureKpa: Float,
    val temperatureC: Float,
    /** جهد بطارية الحساس بالفولت إن أبلغته العائلة، وإلا null. */
    val batteryVolts: Float?,
    /** نسبة بطارية 0..100 إن أبلغتها العائلة، وإلا null. */
    val batteryPercent: Int?,
    val sensorAlarm: Boolean,
    /** موضع مقترح من الحساس نفسه (Sysgration فقط)، وإلا null ويُربط يدوياً. */
    val suggestedWheel: Wheel?,
    val rssi: Int,
    val timestampMs: Long
)

enum class PressureUnit(val label: String) {
    BAR("bar"), PSI("psi"), KPA("kPa");

    fun fromKpa(kpa: Float): Float = when (this) {
        BAR -> kpa / 100f
        PSI -> kpa * 0.1450377f
        KPA -> kpa
    }

    fun format(kpa: Float): String = when (this) {
        BAR -> "%.2f".format(fromKpa(kpa))
        PSI -> "%.1f".format(fromKpa(kpa))
        KPA -> "%.0f".format(fromKpa(kpa))
    }
}

/** عتبات التنبيه، قابلة للضبط من إعدادات التطبيق. */
data class TpmsSettings(
    val unit: PressureUnit = PressureUnit.BAR,
    val lowPressureKpa: Float = 180f,   // 1.80 bar
    val highPressureKpa: Float = 320f,  // 3.20 bar
    val highTemperatureC: Float = 75f,
    val lowBatteryVolts: Float = 2.6f,
    /** قراءة أقدم من هذا تُعرض باهتة مع وقت آخر تحديث، ولا تُخفى. */
    val staleAfterMs: Long = 5 * 60 * 1000L
)

enum class TpmsAlert { LOW_PRESSURE, HIGH_PRESSURE, HIGH_TEMPERATURE, LOW_BATTERY, SENSOR_ALARM }

fun TpmsReading.alerts(settings: TpmsSettings): List<TpmsAlert> = buildList {
    if (pressureKpa in 1f..settings.lowPressureKpa) add(TpmsAlert.LOW_PRESSURE)
    if (pressureKpa > settings.highPressureKpa) add(TpmsAlert.HIGH_PRESSURE)
    if (temperatureC > settings.highTemperatureC) add(TpmsAlert.HIGH_TEMPERATURE)
    if (batteryVolts != null && batteryVolts <= settings.lowBatteryVolts) add(TpmsAlert.LOW_BATTERY)
    if (batteryPercent != null && batteryPercent <= 15) add(TpmsAlert.LOW_BATTERY)
    if (sensorAlarm) add(TpmsAlert.SENSOR_ALARM)
}

fun TpmsReading.isStale(nowMs: Long, settings: TpmsSettings): Boolean =
    nowMs - timestampMs > settings.staleAfterMs
