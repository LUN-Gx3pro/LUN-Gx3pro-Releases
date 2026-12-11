package app.x3pro.quran

import android.content.Context
import androidx.preference.PreferenceManager

/**
 * Favourite reciters and favourite surahs (a surah is remembered together with the reciter and
 * recitation it was starred on, so one tap replays exactly that). Newest first.
 *
 * The list logic (parse / encode / toggle) is pure so it is unit-tested without Android.
 */
object QuranFavorites {

    data class FavSurah(val reciterId: Int, val moshafId: Int, val surah: Int)

    private const val K_RECITERS = "quran_fav_reciters"
    private const val K_SURAHS = "quran_fav_surahs"
    private const val MAX_ITEMS = 200

    // ---------------------------------------------------------------- pure helpers

    fun parseIds(raw: String?): List<Int> =
        raw.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.distinct()

    fun encodeIds(ids: List<Int>): String = ids.joinToString(",")

    fun parseSurahs(raw: String?): List<FavSurah> =
        raw.orEmpty().split(',').mapNotNull { token ->
            val p = token.trim().split(':')
            if (p.size != 3) return@mapNotNull null
            val r = p[0].toIntOrNull() ?: return@mapNotNull null
            val m = p[1].toIntOrNull() ?: return@mapNotNull null
            val s = p[2].toIntOrNull()?.takeIf { it in 1..114 } ?: return@mapNotNull null
            if (r <= 0) null else FavSurah(r, m, s)
        }.distinct()

    fun encodeSurahs(list: List<FavSurah>): String = list.joinToString(",") { "${it.reciterId}:${it.moshafId}:${it.surah}" }

    /** Removes [id] if present, otherwise puts it first. */
    fun toggledIds(list: List<Int>, id: Int): List<Int> =
        if (id in list) list - id else (listOf(id) + list).take(MAX_ITEMS)

    fun toggledSurahs(list: List<FavSurah>, item: FavSurah): List<FavSurah> =
        if (item in list) list - item else (listOf(item) + list).take(MAX_ITEMS)

    // ---------------------------------------------------------------- storage (cached in memory)

    private fun prefs(c: Context) = PreferenceManager.getDefaultSharedPreferences(c.applicationContext)

    @Volatile private var reciterCache: List<Int>? = null
    @Volatile private var surahCache: List<FavSurah>? = null

    fun reciters(c: Context): List<Int> =
        reciterCache ?: parseIds(prefs(c).getString(K_RECITERS, null)).also { reciterCache = it }

    fun surahs(c: Context): List<FavSurah> =
        surahCache ?: parseSurahs(prefs(c).getString(K_SURAHS, null)).also { surahCache = it }

    fun isReciter(c: Context, reciterId: Int) = reciterId in reciters(c)

    fun isSurah(c: Context, reciterId: Int, moshafId: Int, surah: Int) =
        FavSurah(reciterId, moshafId, surah) in surahs(c)

    /** Returns true if the reciter is now a favourite. */
    fun toggleReciter(c: Context, reciterId: Int): Boolean {
        val next = toggledIds(reciters(c), reciterId)
        reciterCache = next
        prefs(c).edit().putString(K_RECITERS, encodeIds(next)).apply()
        return reciterId in next
    }

    /** Returns true if the surah is now a favourite. */
    fun toggleSurah(c: Context, reciterId: Int, moshafId: Int, surah: Int): Boolean {
        val item = FavSurah(reciterId, moshafId, surah)
        val next = toggledSurahs(surahs(c), item)
        surahCache = next
        prefs(c).edit().putString(K_SURAHS, encodeSurahs(next)).apply()
        return item in next
    }
}
