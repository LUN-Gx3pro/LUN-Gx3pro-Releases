package app.x3pro.prayer

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Calculation-method angles (ported from Salatuk's own h6/d parameter table). */
data class PrayerParams(
    val fajrAngle: Double,
    val ishaAngle: Double,
    val ishaMinutes: Double,
    val maghribAngle: Double,
)

/** Computed times for one day. Strings are "HH:mm"; [minutes] is minutes-of-day. */
data class PrayerResult(
    val fajr: String,
    val sunrise: String,
    val dhuhr: String,
    val asr: String,
    val maghrib: String,
    val isha: String,
    val minutes: Map<String, Int>,
)

/**
 * Offline prayer-time computation: a standard solar-position algorithm (the
 * PrayTimes / adhan family), ported line-for-line from the owner's
 * prayer-times.sh so results match the Salatuk app within a minute or two.
 * No network and no bundled database -- it takes coordinates + a UTC offset
 * (which the caller derives from the city's IANA timezone) and the method
 * angles.
 */
object PrayerTimes {
    private const val PI = Math.PI
    private fun sinD(x: Double) = sin(x * PI / 180)
    private fun cosD(x: Double) = cos(x * PI / 180)
    private fun tanD(x: Double) = sinD(x) / cosD(x)
    private fun asinD(x: Double) = atan2(x, sqrt(1 - x * x)) * 180 / PI
    private fun acosD(x: Double) = atan2(sqrt(1 - x * x), x) * 180 / PI
    private fun atanD(x: Double) = atan2(x, 1.0) * 180 / PI
    private fun fix(a: Double, b: Double) = a - b * floor(a / b)

    private fun julian(y0: Int, m0: Int, d: Int): Double {
        var y = y0; var m = m0
        if (m <= 2) { y--; m += 12 }
        val a = y / 100
        val b = 2 - a + a / 4
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + d + b - 1524.5
    }

    fun compute(
        year: Int, month: Int, day: Int,
        lat: Double, lon: Double, altitude: Double,
        tzOffsetHours: Double,
        p: PrayerParams,
        asrFactor: Int,
        highLat: String = "angle",
    ): PrayerResult {
        var decl = 0.0
        var eqt = 0.0
        fun sunpos(jd: Double) {
            val dd = jd - 2451545.0
            val g = fix(357.529 + 0.98560028 * dd, 360.0)
            val q = fix(280.459 + 0.98564736 * dd, 360.0)
            val l = fix(q + 1.915 * sinD(g) + 0.020 * sinD(2 * g), 360.0)
            val e = 23.439 - 0.00000036 * dd
            val ra = fix(atan2(cosD(e) * sinD(l), cosD(l)) * 180 / PI / 15, 24.0)
            decl = asinD(sinD(e) * sinD(l))
            eqt = q / 15 - ra
        }

        val jd = julian(year, month, day) - lon / (15 * 24)
        sunpos(jd)
        val noon = fix(12 - eqt, 24.0)

        fun event(angle: Double, ccw: Boolean): Double? {
            var t = noon
            repeat(3) {
                sunpos(jd + t / 24)
                val nn = fix(12 - eqt, 24.0)
                val c = (-sinD(angle) - sinD(decl) * sinD(lat)) / (cosD(decl) * cosD(lat))
                if (c >= 1 || c <= -1) return null
                t = nn + (if (ccw) -1 else 1) * acosD(c) / 15
            }
            return t
        }

        val alt = if (altitude < 0) 0.0 else altitude
        val sunA = 0.833 + 0.0347 * sqrt(alt)

        val fajr0 = event(p.fajrAngle, true)
        val sunrise0 = event(sunA, true)
        val dhuhr0 = noon
        sunpos(jd + noon / 24)
        val asrAng = -atanD(1 / (asrFactor + tanD(abs(lat - decl))))
        val asr0 = event(asrAng, false)
        val maghA = if (p.maghribAngle > 0) p.maghribAngle else sunA
        val maghrib0 = event(maghA, false)
        var isha0: Double? = if (p.ishaMinutes > 0) {
            event(maghA, false)?.plus(p.ishaMinutes / 60)
        } else {
            event(p.ishaAngle, false)
        }
        var fajrV = fajr0

        // High-latitude fallback when the sun never reaches the required angle.
        if (sunrise0 != null && maghrib0 != null && highLat != "none") {
            var daylen = maghrib0 - sunrise0
            if (daylen < 0) daylen += 24
            val night = 24 - daylen
            if (fajrV == null) {
                val pp = when (highLat) { "angle" -> p.fajrAngle / 60; "seventh" -> 1.0 / 7; else -> 0.5 }
                fajrV = sunrise0 - night * pp
            }
            if (isha0 == null) {
                val pp = when {
                    highLat == "angle" && p.ishaMinutes == 0.0 -> p.ishaAngle / 60
                    highLat == "seventh" -> 1.0 / 7
                    else -> 0.5
                }
                isha0 = maghrib0 + night * pp
            }
        }

        val mins = HashMap<String, Int>()
        fun clock(h: Double?, key: String): String {
            if (h == null) { mins[key] = -1; return "--:--" }
            var t = h + tzOffsetHours - lon / 15
            t -= 24 * floor(t / 24)
            var m = Math.round(t * 60).toInt()
            if (m >= 1440) m -= 1440
            if (m < 0) m += 1440
            mins[key] = m
            return "%02d:%02d".format(m / 60, m % 60)
        }

        return PrayerResult(
            fajr = clock(fajrV, "fajr"),
            sunrise = clock(sunrise0, "sunrise"),
            dhuhr = clock(dhuhr0, "dhuhr"),
            asr = clock(asr0, "asr"),
            maghrib = clock(maghrib0, "maghrib"),
            isha = clock(isha0, "isha"),
            minutes = mins,
        )
    }
}
