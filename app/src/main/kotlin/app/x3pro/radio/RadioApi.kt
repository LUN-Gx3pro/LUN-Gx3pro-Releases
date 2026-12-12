package app.x3pro.radio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A country in the Radio-Browser catalogue. [code] is ISO 3166-1 alpha-2. */
data class RadioCountry(val name: String, val code: String, val stationCount: Int) {
    /** Flag image for the list logo (free, no key). */
    val flagUrl get() = "https://flagcdn.com/w160/${code.lowercase()}.png"
}

/** A playable radio station. [url] is the resolved stream URL. */
data class RadioStation(
    val name: String,
    val url: String,
    val favicon: String,
    val codec: String,
    val bitrate: Int,
)

/**
 * Client for the community Radio-Browser API (https://api.radio-browser.info),
 * which is free and needs no key. The API is mirrored across several servers;
 * we try them in turn so one being down doesn't break radio. Only read
 * endpoints are used -- the country list and a country's stations.
 */
object RadioApi {
    private val SERVERS = listOf(
        "https://de2.api.radio-browser.info",
        "https://de1.api.radio-browser.info",
        "https://nl1.api.radio-browser.info",
        "https://at1.api.radio-browser.info",
    )
    private const val UA = "X3Pro/1.0"

    private fun get(path: String): String {
        var last: Exception? = null
        for (base in SERVERS) {
            try {
                val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 12000
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Accept", "application/json")
                }
                conn.inputStream.use { return it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("no radio-browser server reachable")
    }

    /** All countries that have stations, A->Z by name. */
    fun countries(): List<RadioCountry> {
        val arr = JSONArray(get("/json/countries?hidebroken=true"))
        val out = ArrayList<RadioCountry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val name = o.optString("name").trim()
            val code = o.optString("iso_3166_1").trim()
            val count = o.optInt("stationcount")
            if (name.isNotEmpty() && code.length == 2 && count > 0) {
                out.add(RadioCountry(name, code.uppercase(), count))
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /** Stations in [countryCode] (ISO alpha-2), most-played first, de-duplicated by name. */
    fun stations(countryCode: String): List<RadioStation> {
        val arr = JSONArray(
            get("/json/stations/bycountrycodeexact/${countryCode.uppercase()}?hidebroken=true&order=clickcount&reverse=true&limit=500"),
        )
        val out = ArrayList<RadioStation>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val name = o.optString("name").trim()
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
            if (name.isEmpty() || url.isEmpty()) continue
            if (!seen.add(name.lowercase())) continue
            out.add(RadioStation(name, url, o.optString("favicon").trim(), o.optString("codec").trim(), o.optInt("bitrate")))
        }
        return out
    }
}

/** In-memory catalogue cache so re-opening the radio screen is instant. */
object RadioCache {
    @Volatile var countries: List<RadioCountry>? = null
    val stationsByCountry = HashMap<String, List<RadioStation>>()
}

/** Persistent favorite radio stations stored locally in SharedPreferences. */
object RadioFavorites {
    private const val PREF_FILE = "x3pro_radio_favs"
    private const val KEY_LIST = "favorites_json"

    fun list(context: Context): List<RadioStation> {
        val raw = context.applicationContext
            .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getString(KEY_LIST, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<RadioStation>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val url = o.optString("url").trim()
                val name = o.optString("name").trim()
                if (url.isNotEmpty() && name.isNotEmpty()) {
                    out.add(
                        RadioStation(
                            name = name,
                            url = url,
                            favicon = o.optString("favicon", ""),
                            codec = o.optString("codec", ""),
                            bitrate = o.optInt("bitrate", 0),
                        ),
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    fun isFavorite(context: Context, url: String): Boolean =
        url.isNotBlank() && list(context).any { it.url == url }

    fun toggle(context: Context, station: RadioStation): Boolean {
        val current = list(context).toMutableList()
        val idx = current.indexOfFirst { it.url == station.url }
        val added = if (idx >= 0) {
            current.removeAt(idx)
            false
        } else {
            current.add(0, station)
            true
        }
        save(context, current)
        return added
    }

    private fun save(context: Context, list: List<RadioStation>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject().apply {
                    put("name", s.name)
                    put("url", s.url)
                    put("favicon", s.favicon)
                    put("codec", s.codec)
                    put("bitrate", s.bitrate)
                },
            )
        }
        context.applicationContext
            .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST, arr.toString())
            .apply()
    }
}
