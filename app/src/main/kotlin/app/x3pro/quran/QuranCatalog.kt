package app.x3pro.quran

import android.content.Context
import android.util.Log
import androidx.preference.PreferenceManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** One of the 114 surahs. Names come from assets/quran/surahs.json (see tools/quran). */
data class Surah(
    val number: Int,
    val arabic: String,
    val transliteration: String,
    val meaning: String,
    val french: String,
    val ayahs: Int,
    val makki: Boolean,
)

/**
 * One recitation ("moshaf") by a reciter: a riwaya (Hafs, Warsh...) and style
 * (murattal, mujawwad...). Audio for surah N lives at server + "NNN.mp3".
 */
data class Moshaf(
    val id: Int,
    private val names: Map<String, String>,
    val server: String,
    val surahs: List<Int>,
) {
    fun name(lang: String): String {
        val n = names[lang] ?: names["ar"] ?: ""
        // mp3quran's Latin names all start "Rewayat ..." -- noise on a car screen.
        return if (lang == "ar") n else n.removePrefix("Rewayat ").trim()
    }

    fun url(surah: Int) = server.trimEnd('/') + "/" + String.format(Locale.ROOT, "%03d", surah) + ".mp3"

    internal fun withNames(lang: String, name: String) = copy(names = names + (lang to name))
}

data class Reciter(
    val id: Int,
    private val names: Map<String, String>,
    val moshafs: List<Moshaf>,
) {
    fun name(lang: String): String = names[lang] ?: names["ar"] ?: ""

    /** The usual pick: a complete Hafs murattal if there is one, else the most complete. */
    val defaultMoshaf: Moshaf
        get() = moshafs.firstOrNull { m -> m.surahs.size == 114 && m.name("ar").let { "حفص" in it && "مرتل" in it } }
            ?: moshafs.maxBy { it.surahs.size }

    fun moshaf(id: Int) = moshafs.firstOrNull { it.id == id }
}

/**
 * The Quran audio catalogue: 114 surahs plus every reciter on mp3quran.net
 * (free, no key). A snapshot ships in assets so the screen opens instantly and
 * offline; [refreshAsync] pulls the live catalogue at most once a day so new
 * reciters/servers show up without an app update.
 */
object QuranCatalog {
    private const val TAG = "QuranCatalog"
    private const val API = "https://mp3quran.net/api/v3/reciters?language="
    private const val REFRESH_MS = 24L * 60 * 60 * 1000

    /**
     * The best-known reciters, in the order the "Famous" tab shows them.
     * IDs are mp3quran.net reciter ids (checked against the live API).
     */
    val FEATURED_IDS = listOf(
        123, // Mishary Alafasy
        51, // Abdul Basit Abdul Samad
        118, // Mahmoud Khalil Al-Husary
        112, // Mohamed Siddiq Al-Minshawi
        102, // Maher Al-Muaiqly
        54, // Abdul Rahman Al-Sudais
        31, // Saud Al-Shuraim
        30, // Saad Al-Ghamdi
        92, // Yasser Al-Dosari
        5, // Ahmad Al-Ajmi
        86, // Nasser Al-Qatami
        81, // Fares Abbad
        12, // Idris Abkar
        109, // Muhammad Ayyub
        76, // Ali Jaber
        60, // Abdullah Basfar
        89, // Hani Al-Rifai
        111, // Muhammad Jibreel
        4, // Abu Bakr Al-Shatri
        20, // Khalid Al-Jaleel
        217, // Bandar Baleela
        62, // Abdullah Al-Juhany
        74, // Ali Al-Hudhaifi
        43, // Salah Al-Budair
        121, // Mahmoud Ali Al-Banna
        125, // Mustafa Ismail
        106, // Muhammad Al-Tablawi
        46, // Salah Bukhatir
        80, // Omar Al-Qazabri (Warsh)
        16, // Al-Ayoun Al-Kouchi (Warsh)
        14, // Yassine Al-Jazairi (Warsh)
        253, // Islam Sobhi
        245, // Mansour Al-Salimi
        259, // Ahmad Al-Nufais
        160, // Adel Al-Kalbani
        221, // Raad Al-Kurdi
        1, // Ibrahim Al-Akhdar
        64, // Abdul Rashid Sufi
    )

    /** Better-known Latin spellings where mp3quran's English name is garbled. */
    private val EN_NAMES = mapOf(
        102 to "Maher Al-Muaiqly",
        54 to "Abdul Rahman Al-Sudais",
        51 to "Abdul Basit Abdul Samad",
        46 to "Salah Bukhatir",
        12 to "Idris Abkar",
        160 to "Adel Al-Kalbani",
        4 to "Abu Bakr Al-Shatri",
        14 to "Yassine Al-Jazairi",
        16 to "Al-Ayoun Al-Kouchi",
        1 to "Ibrahim Al-Akhdar",
        121 to "Mahmoud Ali Al-Banna",
        106 to "Muhammad Al-Tablawi",
        89 to "Hani Al-Rifai",
        60 to "Abdullah Basfar",
        5 to "Ahmad Al-Ajmi",
        86 to "Nasser Al-Qatami",
        64 to "Abdul Rashid Sufi",
    )

    @Volatile private var surahsCache: List<Surah>? = null
    @Volatile private var recitersCache: List<Reciter>? = null
    @Volatile private var refreshing = false

    /** "ar" / "en" / "fr" -- the keys names are stored under. */
    fun lang(context: Context) = app.x3pro.i18n.AppLanguage.current(context)

    fun surahs(context: Context): List<Surah> = surahsCache ?: synchronized(this) {
        surahsCache ?: parseSurahs(asset(context, "quran/surahs.json")).also { surahsCache = it }
    }

    fun surah(context: Context, n: Int) = surahs(context).getOrNull(n - 1)

    fun reciters(context: Context): List<Reciter> = recitersCache ?: synchronized(this) {
        recitersCache ?: run {
            val snapshot = parseSnapshot(asset(context, "quran/reciters.json"))
            val lang = lang(context)
            val live = liveFile(context, lang).takeIf { it.exists() }?.let { f ->
                runCatching { mergeLive(snapshot, lang, f.readText()) }.getOrNull()
            }
            (live ?: snapshot).also { recitersCache = it }
        }
    }

    fun reciter(context: Context, id: Int) = reciters(context).firstOrNull { it.id == id }

    fun featured(context: Context): List<Reciter> {
        val byId = reciters(context).associateBy { it.id }
        return FEATURED_IDS.mapNotNull { byId[it] }
    }

    /** Everyone, A->Z by name in the current language. */
    fun all(context: Context): List<Reciter> {
        val lang = lang(context)
        val collator = java.text.Collator.getInstance(app.x3pro.i18n.AppLanguage.locale(context))
        return reciters(context).sortedWith { a, b -> collator.compare(sortKey(a.name(lang)), sortKey(b.name(lang))) }
    }

    /** Display name, with nicer Latin spellings for the famous reciters. */
    fun displayName(r: Reciter, lang: String): String =
        if (lang == "en") EN_NAMES[r.id] ?: r.name(lang) else r.name(lang)

    /** Drop honorifics ("Sheikh", "Al-Qari") so names sort and initial by the actual name. */
    fun sortKey(name: String): String = name.trim()
        .removePrefix("الشيخ ").removePrefix("شيخ ").removePrefix("القارئ ")
        .removePrefix("Shaik ").removePrefix("Sheikh ").removePrefix("Al-Qaria ")
        .trim()

    /**
     * Fetches the live catalogue for the current language (at most once a
     * day), caches it, and calls [onUpdated] on a background thread if the
     * in-memory catalogue changed. Failures are silent: the snapshot stays.
     */
    fun refreshAsync(context: Context, onUpdated: () -> Unit) {
        val app = context.applicationContext
        val lang = lang(context)
        val file = liveFile(app, lang)
        if (refreshing || (file.exists() && System.currentTimeMillis() - file.lastModified() < REFRESH_MS)) return
        refreshing = true
        Thread {
            try {
                val apiLang = if (lang == "en") "eng" else lang
                val conn = (URL(API + apiLang).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 15000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "X3Pro/1.0")
                    setRequestProperty("Accept", "application/json")
                }
                val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                val snapshot = parseSnapshot(asset(app, "quran/reciters.json"))
                val merged = mergeLive(snapshot, lang, body)
                if (merged.size >= snapshot.size / 2) { // sanity: never replace with a broken/partial list
                    file.parentFile?.mkdirs()
                    file.writeText(body)
                    recitersCache = merged
                    onUpdated()
                }
            } catch (e: Exception) {
                Log.w(TAG, "live catalogue refresh failed: ${e.message}")
            } finally {
                refreshing = false
            }
        }.apply { isDaemon = true }.start()
    }

    // ---------------------------------------------------------------- parsing

    private fun asset(context: Context, path: String) =
        context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun liveFile(context: Context, lang: String) =
        File(context.applicationContext.filesDir, "quran/reciters_live_$lang.json")

    private fun parseSurahs(json: String): List<Surah> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Surah(
                number = o.getInt("n"),
                arabic = o.getString("ar"),
                transliteration = o.getString("en"),
                meaning = o.optString("meaning"),
                french = o.optString("fr"),
                ayahs = o.getInt("ayahs"),
                makki = o.getBoolean("makki"),
            )
        }
    }

    private fun surahList(s: String): List<Int> =
        if (s == "all") (1..114).toList()
        else s.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..114 }.distinct().sorted()

    private fun names(o: JSONObject) = buildMap {
        for (k in listOf("ar", "en", "fr")) o.optString(k).takeIf { it.isNotBlank() }?.let { put(k, it) }
    }

    private fun parseSnapshot(json: String): List<Reciter> {
        val arr = JSONArray(json)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val ms = o.getJSONArray("m")
            val moshafs = (0 until ms.length()).map { j ->
                val m = ms.getJSONObject(j)
                Moshaf(m.getInt("id"), names(m), m.getString("s"), surahList(m.getString("l")))
            }.filter { it.surahs.isNotEmpty() && it.server.startsWith("https://") }
            if (moshafs.isEmpty()) null else Reciter(o.getInt("id"), names(o), moshafs)
        }
    }

    /**
     * Live API (one language) over the snapshot: live reciters/servers/surah
     * lists win, the other languages' names are kept from the snapshot.
     */
    private fun mergeLive(snapshot: List<Reciter>, lang: String, body: String): List<Reciter> {
        val old = snapshot.associateBy { it.id }
        val arr = JSONObject(body).getJSONArray("reciters")
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val id = o.getInt("id")
            val prev = old[id]
            val ms = o.getJSONArray("moshaf")
            val moshafs = (0 until ms.length()).map { j ->
                val m = ms.getJSONObject(j)
                val mid = m.getInt("id")
                val base = prev?.moshaf(mid)
                val server = m.getString("server").trim()
                val list = surahList(m.optString("surah_list"))
                (base?.copy(server = server, surahs = list) ?: Moshaf(mid, emptyMap(), server, list))
                    .withNames(lang, m.getString("name").trim())
            }.filter { it.surahs.isNotEmpty() && it.server.startsWith("https://") }
            if (moshafs.isEmpty()) return@mapNotNull null
            val nameMap = buildMap {
                for (k in listOf("ar", "en", "fr")) prev?.name(k)?.takeIf { it.isNotBlank() }?.let { put(k, it) }
                put(lang, o.getString("name").trim())
            }
            Reciter(id, nameMap, moshafs)
        }
    }
}

/** What was last played, so the car screen can offer "Continue listening". */
object QuranPrefs {
    private const val K_RECITER = "quran_last_reciter"
    private const val K_MOSHAF = "quran_last_moshaf"
    private const val K_SURAH = "quran_last_surah"
    private const val K_POS = "quran_last_pos_ms"
    private const val K_REPEAT = "quran_repeat_surah"
    private const val K_TAB = "quran_tab_all"

    data class Last(val reciterId: Int, val moshafId: Int, val surah: Int, val positionMs: Long)

    private fun prefs(c: Context) = PreferenceManager.getDefaultSharedPreferences(c.applicationContext)

    fun last(c: Context): Last? {
        val p = prefs(c)
        val r = p.getInt(K_RECITER, -1).takeIf { it > 0 } ?: return null
        return Last(r, p.getInt(K_MOSHAF, -1), p.getInt(K_SURAH, 1).coerceIn(1, 114), p.getLong(K_POS, 0L))
    }

    fun saveLast(c: Context, reciterId: Int, moshafId: Int, surah: Int, positionMs: Long) {
        prefs(c).edit()
            .putInt(K_RECITER, reciterId).putInt(K_MOSHAF, moshafId)
            .putInt(K_SURAH, surah).putLong(K_POS, positionMs.coerceAtLeast(0L))
            .apply()
    }

    fun repeatSurah(c: Context) = prefs(c).getBoolean(K_REPEAT, false)
    fun setRepeatSurah(c: Context, on: Boolean) = prefs(c).edit().putBoolean(K_REPEAT, on).apply()

    fun showAll(c: Context) = prefs(c).getBoolean(K_TAB, false)
    fun setShowAll(c: Context, on: Boolean) = prefs(c).edit().putBoolean(K_TAB, on).apply()
}
