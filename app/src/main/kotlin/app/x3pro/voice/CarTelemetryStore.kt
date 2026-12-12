package app.x3pro.voice

import android.content.Context
import app.x3pro.obd.ObdSnapshot
import app.x3pro.prayer.PrayerPrefs
import app.x3pro.video.WeatherProvider

/**
 * Latest car data (OBD-II), weather and prayer times in one place, so the voice assistant can answer
 * "حالة السيارة / حرارة المحرك / جهد البطارية / متى الصلاة / كيف الطقس" immediately and OFFLINE, and warn
 * proactively (coolant >= 105 C, battery < 11.6 V, 5 minute cooldown per alert).
 *
 * Feeds: the OBD readings screen (ObdClient snapshots), the weather updaters, PrayerPrefs (computed
 * offline). Main thread only for [updateObd] / [alertSink]; the getters are safe anywhere.
 *
 * NOTE: OBD data only flows while an ObdClient is connected (today: while the readings screen is
 * open), so answers older than [OBD_FRESH_MS] are reported as unavailable instead of stale numbers.
 */
object CarTelemetryStore {

    private const val OBD_FRESH_MS = 30_000L
    private const val WEATHER_FRESH_MS = 30 * 60_000L

    @Volatile private var obd: ObdSnapshot? = null
    @Volatile private var obdAt = 0L
    @Volatile private var weather: WeatherProvider.Weather? = null
    @Volatile private var weatherAt = 0L
    private val tracker = TelemetryRules.AlertTracker()

    /** Speaks an alert; returns true only if it was actually announced (so the cooldown starts). */
    @Volatile var alertSink: ((String) -> Boolean)? = null

    fun updateObd(s: ObdSnapshot, now: Long = System.currentTimeMillis()) {
        obd = s
        obdAt = now
        if (!s.connected) return
        val alert = tracker.check(s.coolantC, TelemetryRules.parseVoltage(s.batteryV), s.rpm) ?: return
        if (alertSink?.invoke(alert.text) == true) tracker.consume(alert)
    }

    fun updateWeather(w: WeatherProvider.Weather, now: Long = System.currentTimeMillis()) {
        weather = w
        weatherAt = now
    }

    private fun freshObd(now: Long = System.currentTimeMillis()): ObdSnapshot? =
        obd?.takeIf { it.connected && now - obdAt <= OBD_FRESH_MS }

    fun carStatusSentence(): String {
        val s = freshObd() ?: return TelemetryRules.NO_OBD
        return TelemetryRules.carStatusSentence(
            s.speedKmh, s.rpm, s.coolantC, TelemetryRules.parseVoltage(s.batteryV), s.loadPct, s.dtcs.size,
        )
    }

    fun engineTempSentence(): String = TelemetryRules.engineTempSentence(freshObd()?.coolantC)

    fun batterySentence(): String = TelemetryRules.batterySentence(TelemetryRules.parseVoltage(freshObd()?.batteryV))

    /** Offline: computed from the saved prayer city. */
    fun prayerSentence(ctx: Context): String {
        val next = runCatching {
            val today = PrayerPrefs.today(ctx)
            if (today == null) null else TelemetryRules.nextPrayer(today.minutes, PrayerPrefs.nowMinutes(ctx))
        }.getOrNull()
        return TelemetryRules.prayerSentence(next)
    }

    fun hasFreshWeather(now: Long = System.currentTimeMillis()): Boolean =
        weather != null && now - weatherAt <= WEATHER_FRESH_MS

    /** Sentence for the last known weather (any age), or null if there never was one. */
    fun weatherSentence(ctx: Context): String? {
        val w = weather ?: return null
        val condition = runCatching { WeatherProvider.conditionLabel(ctx, w.code) }.getOrDefault("")
        return TelemetryRules.weatherSentence(w.place, condition, w.temp, w.feelsLike, w.high, w.low, w.windKmh)
    }
}
