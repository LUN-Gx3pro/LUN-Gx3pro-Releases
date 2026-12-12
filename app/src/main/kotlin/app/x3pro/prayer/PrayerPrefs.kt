package app.x3pro.prayer

import android.content.Context
import androidx.preference.PreferenceManager
import app.x3pro.R
import app.x3pro.i18n.AppLanguage
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.format.DateTimeFormatter

/** A geocoded place the user can pick for prayer times. */
data class PrayerCity(
    val name: String,
    val country: String,
    val admin: String,
    val lat: Double,
    val lon: Double,
    val elevation: Double,
    val tzId: String,
    /** The name in the other script (Arabic ↔ Latin), for display only; not persisted. */
    val altName: String = "",
)

object PrayerPrefs {
    private const val K_SET = "prayer_city_set"
    private const val K_NAME = "prayer_city_name"
    private const val K_COUNTRY = "prayer_city_country"
    private const val K_LAT = "prayer_city_lat"
    private const val K_LON = "prayer_city_lon"
    private const val K_ELEV = "prayer_city_elev"
    private const val K_TZ = "prayer_city_tz"
    private const val K_METHOD = "prayer_method"
    private const val K_HANAFI = "prayer_hanafi"

    private fun p(c: Context) = PreferenceManager.getDefaultSharedPreferences(c.applicationContext)

    fun isSet(c: Context) = p(c).getBoolean(K_SET, false)

    fun city(c: Context): PrayerCity? {
        val sp = p(c)
        if (!sp.getBoolean(K_SET, false)) return null
        return PrayerCity(
            sp.getString(K_NAME, "") ?: "",
            sp.getString(K_COUNTRY, "") ?: "",
            "",
            sp.getString(K_LAT, "0")!!.toDoubleOrNull() ?: 0.0,
            sp.getString(K_LON, "0")!!.toDoubleOrNull() ?: 0.0,
            sp.getString(K_ELEV, "0")!!.toDoubleOrNull() ?: 0.0,
            sp.getString(K_TZ, "UTC") ?: "UTC",
        )
    }

    fun save(c: Context, city: PrayerCity) {
        p(c).edit()
            .putBoolean(K_SET, true)
            .putString(K_NAME, city.name)
            .putString(K_COUNTRY, city.country)
            .putString(K_LAT, city.lat.toString())
            .putString(K_LON, city.lon.toString())
            .putString(K_ELEV, city.elevation.toString())
            .putString(K_TZ, city.tzId)
            .apply()
    }

    fun method(c: Context): String = p(c).getString(K_METHOD, "mwl") ?: "mwl"
    fun hanafi(c: Context): Boolean = p(c).getBoolean(K_HANAFI, false)

    /** Compute today's times (in the city's timezone). Null if no city set. */
    fun today(c: Context): PrayerResult? = forDate(c, null)

    fun forDate(c: Context, date: LocalDate?): PrayerResult? {
        val city = city(c) ?: return null
        val zone = runCatching { ZoneId.of(city.tzId) }.getOrDefault(ZoneId.systemDefault())
        val d = date ?: LocalDate.now(zone)
        val offsetSec = zone.rules.getOffset(d.atTime(12, 0)).totalSeconds
        return PrayerTimes.compute(
            d.year, d.monthValue, d.dayOfMonth,
            city.lat, city.lon, city.elevation,
            offsetSec / 3600.0,
            PrayerMethods.params(method(c)),
            if (hanafi(c)) 2 else 1,
        )
    }

    /** Current local time (minutes-of-day) in the city's timezone. */
    fun nowMinutes(c: Context): Int {
        val city = city(c) ?: return 0
        val zone = runCatching { ZoneId.of(city.tzId) }.getOrDefault(ZoneId.systemDefault())
        val now = LocalDateTime.now(zone)
        return now.hour * 60 + now.minute
    }

    /** Today's Gregorian + Hijri date label in the city's timezone. */
    fun dateLabel(c: Context): String {
        val city = city(c)
        val zone = city?.let { runCatching { ZoneId.of(it.tzId) }.getOrNull() } ?: ZoneId.systemDefault()
        val d = LocalDate.now(zone)
        val greg = runCatching {
            d.format(DateTimeFormatter.ofPattern(c.getString(R.string.car_date_pattern), AppLanguage.locale(c)))
        }.getOrElse { d.toString() }
        val hijri = hijriLabel(c)
        return if (hijri != null) "$greg  ·  $hijri" else greg
    }

    /** Today's Hijri date ("1 Jumada II 1448 AH", localized) in the city's (or system) timezone, or null. */
    fun hijriLabel(c: Context): String? {
        val zone = city(c)?.let { runCatching { ZoneId.of(it.tzId) }.getOrNull() } ?: ZoneId.systemDefault()
        return runCatching {
            val h = HijrahDate.from(LocalDate.now(zone))
            val day = h[java.time.temporal.ChronoField.DAY_OF_MONTH]
            val mon = c.resources.getStringArray(R.array.car_hijri_months)
                .getOrElse(h[java.time.temporal.ChronoField.MONTH_OF_YEAR] - 1) { "" }
            val yr = h[java.time.temporal.ChronoField.YEAR]
            c.getString(R.string.car_hijri_date, day, mon, yr)
        }.getOrNull()
    }

    /**
     * Online fallback (Open-Meteo geocoding, free, no key) for places missing
     * from the offline [PrayerCityDb]. Exact English-style names only.
     */
    fun searchCitiesOnline(query: String): List<PrayerCity> {
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" +
            URLEncoder.encode(query, "UTF-8") + "&count=15&language=en&format=json"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 15000
            setRequestProperty("User-Agent", "X3Pro/1.0")
            setRequestProperty("Accept", "application/json")
        }
        val text = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        conn.disconnect()
        val arr = JSONObject(text).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<PrayerCity>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                PrayerCity(
                    o.optString("name"),
                    o.optString("country"),
                    o.optString("admin1"),
                    o.optDouble("latitude", 0.0),
                    o.optDouble("longitude", 0.0),
                    o.optDouble("elevation", 0.0),
                    o.optString("timezone", "UTC"),
                ),
            )
        }
        return out
    }
}
