package app.x3pro.video

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import app.x3pro.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/**
 * Current weather and today's high/low for the car home screen, from Open-Meteo
 * (no API key) at the phone's last known coarse location. Returns null when
 * location permission or a fix isn't available, or the network fails.
 */
object WeatherProvider {

    fun lastLocation(context: Context): Location? {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val lm = context.getSystemService(LocationManager::class.java)
        return try {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
        } catch (e: SecurityException) {
            null
        }
    }

    /** Everything the car's weather card shows. Temperatures in °C, wind in km/h. */
    data class Weather(
        val temp: Int,
        val feelsLike: Int,
        val high: Int,
        val low: Int,
        val humidity: Int,
        val windKmh: Int,
        val code: Int,
        val isDay: Boolean,
        val place: String?,
    )

    /** What the card's icon draws, from a WMO weather code. */
    enum class Kind { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, THUNDER }

    fun kind(code: Int): Kind = when (code) {
        0 -> Kind.CLEAR
        1, 2 -> Kind.PARTLY
        45, 48 -> Kind.FOG
        in 51..57 -> Kind.DRIZZLE
        in 61..67, in 80..82 -> Kind.RAIN
        in 71..77, 85, 86 -> Kind.SNOW
        in 95..99 -> Kind.THUNDER
        else -> Kind.CLOUDY
    }

    /**
     * Current conditions plus today's high/low, or null without location
     * permission/fix or network. Blocking -- call off the main thread.
     */
    fun fetchWeather(context: Context): Weather? {
        val loc = lastLocation(context)
        val savedCity = if (loc == null) app.x3pro.prayer.PrayerPrefs.city(context) else null
        val lat = loc?.latitude ?: savedCity?.lat ?: return null
        val lon = loc?.longitude ?: savedCity?.lon ?: return null
        val url = URL(
            ("https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day" +
                "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto")
                .format(java.util.Locale.US, lat, lon)
        )
        return runCatching {
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            conn.disconnect()
            val json = JSONObject(body)
            val current = json.getJSONObject("current")
            val daily = json.getJSONObject("daily")
            Weather(
                temp = current.getDouble("temperature_2m").roundToInt(),
                feelsLike = current.getDouble("apparent_temperature").roundToInt(),
                high = daily.getJSONArray("temperature_2m_max").getDouble(0).roundToInt(),
                low = daily.getJSONArray("temperature_2m_min").getDouble(0).roundToInt(),
                humidity = current.getDouble("relative_humidity_2m").roundToInt(),
                windKmh = current.getDouble("wind_speed_10m").roundToInt(),
                code = current.getInt("weather_code"),
                isDay = current.optInt("is_day", 1) == 1,
                place = savedCity?.name ?: placeName(context, lat, lon),
            )
        }.getOrNull()
    }

    /** Town name for coordinates in the app language, via the platform geocoder; null if unavailable. */
    @Suppress("DEPRECATION")
    private fun placeName(context: Context, lat: Double, lon: Double): String? = runCatching {
        if (!android.location.Geocoder.isPresent()) return null
        android.location.Geocoder(context, app.x3pro.i18n.AppLanguage.locale(context))
            .getFromLocation(lat, lon, 1)
            ?.firstOrNull()
            ?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
    }.getOrNull()

    /** Localized condition name ("Partly cloudy") for a WMO code. */
    fun conditionLabel(context: Context, code: Int): String = describe(context, code)

    /** WMO weather interpretation codes, as documented by Open-Meteo. */
    private fun describe(context: Context, code: Int): String {
        val res = when (code) {
            0 -> R.string.car_weather_clear
            1, 2 -> R.string.car_weather_partly_cloudy
            3 -> R.string.car_weather_cloudy
            45, 48 -> R.string.car_weather_fog
            in 51..57 -> R.string.car_weather_drizzle
            in 61..67, in 80..82 -> R.string.car_weather_rain
            in 71..77, 85, 86 -> R.string.car_weather_snow
            in 95..99 -> R.string.car_weather_thunderstorm
            else -> null
        }
        return res?.let { context.getString(it) } ?: ""
    }
}
