package app.x3pro.tpms

import android.content.Context
import org.json.JSONObject

/**
 * حفظ ربط الحساسات بالإطارات وآخر قراءة لكل إطار والإعدادات.
 * آخر قراءة تبقى معروضة بعد إعادة التشغيل مع وقتها، ولا تُقدَّم كقراءة حية.
 */
class TpmsStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("tpms_ble", Context.MODE_PRIVATE)

    /** ربط حساس بإطار. ربط حساس جديد بإطار مشغول يستبدل القديم. */
    fun bind(wheel: Wheel, sensorId: String) {
        val bindings = bindings().toMutableMap()
        bindings.entries.removeIf { it.value == sensorId }
        bindings[wheel] = sensorId
        prefs.edit().putString(KEY_BINDINGS, JSONObject(
            bindings.mapKeys { it.key.name }
        ).toString()).apply()
    }

    fun unbind(wheel: Wheel) {
        val bindings = bindings().toMutableMap()
        bindings.remove(wheel)
        prefs.edit().putString(KEY_BINDINGS, JSONObject(
            bindings.mapKeys { it.key.name }
        ).toString()).apply()
    }

    fun bindings(): Map<Wheel, String> {
        val raw = prefs.getString(KEY_BINDINGS, null) ?: return emptyMap()
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        return Wheel.values().mapNotNull { wheel ->
            json.optString(wheel.name).takeIf { it.isNotEmpty() }?.let { wheel to it }
        }.toMap()
    }

    fun wheelOf(sensorId: String): Wheel? =
        bindings().entries.firstOrNull { it.value == sensorId }?.key

    /** تبديل موضعي إطارين عند تدوير الإطارات. */
    fun swap(a: Wheel, b: Wheel) {
        val bindings = bindings().toMutableMap()
        val sensorA = bindings[a]
        val sensorB = bindings[b]
        if (sensorB == null) bindings.remove(a) else bindings[a] = sensorB
        if (sensorA == null) bindings.remove(b) else bindings[b] = sensorA
        prefs.edit().putString(KEY_BINDINGS, JSONObject(
            bindings.mapKeys { it.key.name }
        ).toString()).apply()
    }

    fun saveReading(wheel: Wheel, reading: TpmsReading) {
        val json = JSONObject()
            .put("sensorId", reading.sensorId)
            .put("family", reading.family.name)
            .put("pressureKpa", reading.pressureKpa.toDouble())
            .put("temperatureC", reading.temperatureC.toDouble())
            .put("batteryVolts", reading.batteryVolts?.toDouble() ?: JSONObject.NULL)
            .put("batteryPercent", reading.batteryPercent ?: JSONObject.NULL)
            .put("sensorAlarm", reading.sensorAlarm)
            .put("rssi", reading.rssi)
            .put("timestampMs", reading.timestampMs)
        prefs.edit().putString(KEY_READING_PREFIX + wheel.name, json.toString()).apply()
    }

    fun lastReading(wheel: Wheel): TpmsReading? {
        val raw = prefs.getString(KEY_READING_PREFIX + wheel.name, null) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return TpmsReading(
            sensorId = json.optString("sensorId"),
            family = runCatching {
                SensorFamily.valueOf(json.optString("family"))
            }.getOrDefault(SensorFamily.PECHAM_BR),
            pressureKpa = json.optDouble("pressureKpa").toFloat(),
            temperatureC = json.optDouble("temperatureC").toFloat(),
            batteryVolts = if (json.isNull("batteryVolts")) null
                else json.optDouble("batteryVolts").toFloat(),
            batteryPercent = if (json.isNull("batteryPercent")) null
                else json.optInt("batteryPercent"),
            sensorAlarm = json.optBoolean("sensorAlarm"),
            suggestedWheel = wheel,
            rssi = json.optInt("rssi"),
            timestampMs = json.optLong("timestampMs")
        )
    }

    fun saveSettings(settings: TpmsSettings) {
        prefs.edit()
            .putString("unit", settings.unit.name)
            .putFloat("lowKpa", settings.lowPressureKpa)
            .putFloat("highKpa", settings.highPressureKpa)
            .putFloat("highTempC", settings.highTemperatureC)
            .putFloat("lowBatteryVolts", settings.lowBatteryVolts)
            .apply()
    }

    fun settings(): TpmsSettings {
        val defaults = TpmsSettings()
        return TpmsSettings(
            unit = runCatching {
                PressureUnit.valueOf(prefs.getString("unit", defaults.unit.name)!!)
            }.getOrDefault(defaults.unit),
            lowPressureKpa = prefs.getFloat("lowKpa", defaults.lowPressureKpa),
            highPressureKpa = prefs.getFloat("highKpa", defaults.highPressureKpa),
            highTemperatureC = prefs.getFloat("highTempC", defaults.highTemperatureC),
            lowBatteryVolts = prefs.getFloat("lowBatteryVolts", defaults.lowBatteryVolts)
        )
    }

    private companion object {
        const val KEY_BINDINGS = "bindings"
        const val KEY_READING_PREFIX = "reading_"
    }
}
