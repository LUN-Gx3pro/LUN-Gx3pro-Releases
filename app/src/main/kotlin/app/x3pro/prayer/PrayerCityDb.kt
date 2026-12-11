package app.x3pro.prayer

import android.content.Context
import android.telephony.TelephonyManager
import java.io.File
import java.io.RandomAccessFile
import java.lang.ref.SoftReference
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Offline city search over the list Salatuk ships (218k cities with English,
 * Arabic and French names, coordinates, altitude and timezone), bundled as
 * `assets/prayer/cities.bin` (gzipped TSV; a `.gz` name would be unpacked by the build) by `tools/build-prayer-cities.sh`.
 *
 * The first search unpacks the list to app storage and builds a [CityIndex]
 * (about a second); the index is then kept behind a soft reference.
 */
object PrayerCityDb {
    private const val CITIES = "prayer/cities.bin"
    private const val COUNTRIES = "prayer/countries.tsv"

    private class Country(val code: String, val en: String, val ar: String, val fr: String)

    private class Loaded(
        val index: CityIndex,
        val file: File,
        val offsets: IntArray,
        val countries: List<Country>,
    )

    @Volatile private var cache: SoftReference<Loaded>? = null
    private val lock = Any()

    /** Builds the index in the background so the first search is instant. */
    fun warmUp(c: Context) {
        val app = c.applicationContext
        Thread({ runCatching { load(app) } }, "prayer-city-index").start()
    }

    /**
     * Cities matching [query], best first. [lang] ("ar", "fr", "en") picks the
     * name shown and saved; the other script goes in [PrayerCity.altName].
     */
    fun search(c: Context, query: String, lang: String, limit: Int = 30): List<PrayerCity> {
        val db = load(c.applicationContext)
        val rows = db.index.search(query, db.index.countryIndex(deviceCountry(c)), limit)
        if (rows.isEmpty()) return emptyList()
        return RandomAccessFile(db.file, "r").use { f ->
            rows.asList().mapNotNull { row ->
                val start = db.offsets[row]
                val buf = ByteArray(db.offsets[row + 1] - start)
                f.seek(start.toLong())
                f.readFully(buf)
                toCity(String(buf, Charsets.UTF_8).substringBefore('\n'), db, row, lang)
            }
        }
    }

    private fun toCity(line: String, db: Loaded, row: Int, lang: String): PrayerCity? {
        val f = line.split('\t')
        if (f.size < 8) return null
        val en = f[0]
        val ar = f[1]
        val fr = f[2].ifBlank { en }
        val name = when (lang) {
            "ar" -> ar.ifBlank { en }
            "fr" -> fr
            else -> en
        }
        val alt = if (lang == "ar") en else ar
        val country = db.countries.getOrNull(db.index.rowCountry(row))?.let {
            when (lang) {
                "ar" -> it.ar.ifBlank { it.en }
                "fr" -> it.fr.ifBlank { it.en }
                else -> it.en
            }
        } ?: f[5]
        return PrayerCity(
            name = name,
            country = country,
            admin = "",
            lat = f[3].toDoubleOrNull() ?: return null,
            lon = f[4].toDoubleOrNull() ?: return null,
            elevation = f[6].toDoubleOrNull() ?: 0.0,
            tzId = f[7].ifBlank { "UTC" },
            altName = if (alt == name) "" else alt,
        )
    }

    private fun deviceCountry(c: Context): String? {
        val tm = c.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        return listOfNotNull(
            runCatching { tm?.networkCountryIso }.getOrNull(),
            runCatching { tm?.simCountryIso }.getOrNull(),
            Locale.getDefault().country,
        ).firstOrNull { it.length == 2 }
    }

    private fun load(c: Context): Loaded {
        cache?.get()?.let { return it }
        synchronized(lock) {
            cache?.get()?.let { return it }
            val countries = c.assets.open(COUNTRIES).bufferedReader().useLines { lines ->
                lines.mapNotNull { l ->
                    val f = l.split('\t')
                    if (f.size < 4) null else Country(f[0], f[1], f[2], f[3])
                }.toList()
            }
            val bytes = GZIPInputStream(c.assets.open(CITIES), 1 shl 16).use { it.readBytes() }
            val file = File(c.noBackupFilesDir, "prayer_cities.tsv")
            if (file.length() != bytes.size.toLong()) {
                val tmp = File(file.path + ".tmp")
                tmp.writeBytes(bytes)
                tmp.renameTo(file)
            }
            val builder = CityIndex.Builder(countries.map { it.code to listOf(it.en, it.ar, it.fr) })
            var offsets = IntArray(1 shl 18)
            var n = 0
            var start = 0
            for (i in bytes.indices) {
                if (bytes[i] != '\n'.code.toByte()) continue
                val f = String(bytes, start, i - start, Charsets.UTF_8).split('\t')
                if (f.size >= 8) {
                    if (n + 2 > offsets.size) offsets = offsets.copyOf(offsets.size * 2)
                    builder.add(en = f[0], fr = f[2], ar = f[1], countryCode = f[5])
                    offsets[n++] = start
                    offsets[n] = i + 1
                }
                start = i + 1
            }
            // Rows are contiguous lines, so each row's end is the next row's start.
            val loaded = Loaded(builder.build(), file, offsets.copyOf(n + 1), countries)
            cache = SoftReference(loaded)
            return loaded
        }
    }
}
