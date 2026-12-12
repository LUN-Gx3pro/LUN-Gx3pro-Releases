package app.x3pro.prayer

import java.text.Normalizer

/**
 * Search-key normalization shared by the city index and user queries, so that
 * "N'Gaous", "ngaous", "Ngaous" and "NGAOUS" all reduce to the same key, and
 * Arabic spellings that differ only in hamza/alef forms, ta marbuta, alef
 * maqsura, harakat, tatweel or the leading article "ال" match each other.
 *
 * Latin keys are additionally folded phonetically (dj→j, ou→u, ch/sh→x, c/q→k,
 * y→i, w→u, doubled letters collapsed) so common French/English transliteration
 * variants ("Djelfa"/"Jelfa", "Ouargla"/"Wargla", "Annaba"/"Anaba") collide.
 * Keys contain no spaces or punctuation.
 */
object CityKey {
    fun isArabic(s: CharSequence): Boolean = s.any {
        it in '؀'..'ۿ' || it in 'ݐ'..'ݿ' || it in 'ࢠ'..'ࣿ' ||
            it in 'ﭐ'..'﷿' || it in 'ﹰ'..'﻿'
    }

    fun of(s: String): String {
        if (s.isEmpty()) return ""
        val src = if (s.all { it.code < 0x80 }) s else Normalizer.normalize(s, Normalizer.Form.NFKD)
        val raw = StringBuilder(src.length)
        var wordStart = 0
        fun endWord() {
            // Drop a leading Arabic article "ال" when at least two letters remain.
            if (raw.length - wordStart >= 4 && raw[wordStart] == 'ا' && raw[wordStart + 1] == 'ل') {
                raw.delete(wordStart, wordStart + 2)
            }
            wordStart = raw.length
        }
        for (ch in src) {
            when (Character.getType(ch).toByte()) {
                Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
                Character.COMBINING_SPACING_MARK, Character.FORMAT -> continue
            }
            if (ch == 'ـ') continue // tatweel
            when (ch) {
                'ß' -> raw.append("ss")
                'æ', 'Æ' -> raw.append("ae")
                'œ', 'Œ' -> raw.append("oe")
                'ø', 'Ø' -> raw.append('o')
                'ł', 'Ł' -> raw.append('l')
                'đ', 'Đ', 'ð' -> raw.append('d')
                'ı' -> raw.append('i')
                'þ' -> raw.append("th")
                'ة' -> raw.append('ه')
                'ھ', 'ہ', 'ە' -> raw.append('ه')
                'ى', 'ی', 'ې' -> raw.append('ي')
                'ٱ' -> raw.append('ا')
                'ک', 'گ' -> raw.append('ك')
                'ڨ' -> raw.append('ق')
                'ڤ' -> raw.append('ف')
                'پ' -> raw.append('ب')
                'چ' -> raw.append('ج')
                'ژ' -> raw.append('ز')
                else -> when {
                    Character.isDigit(ch) -> raw.append('0' + Character.digit(ch, 10))
                    Character.isLetter(ch) -> raw.append(ch.lowercaseChar())
                    else -> endWord()
                }
            }
        }
        endWord()

        val out = StringBuilder(raw.length)
        fun put(c: Char) {
            if (out.isEmpty() || out[out.length - 1] != c) out.append(c)
        }
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            val n = if (i + 1 < raw.length) raw[i + 1] else '\u0000'
            when {
                c == 'd' && n == 'j' -> { put('j'); i += 2 }
                c == 'o' && n == 'u' -> { put('u'); i += 2 }
                c == 'p' && n == 'h' -> { put('f'); i += 2 }
                (c == 's' || c == 'c') && n == 'h' -> { put('x'); i += 2 }
                (c == 'k' || c == 'g' || c == 't') && n == 'h' -> { put(c); i += 2 }
                c == 'c' && n == 'k' -> { put('k'); i += 2 }
                c == 'c' -> { put(if (n == 'e' || n == 'i' || n == 'y') 's' else 'k'); i++ }
                c == 'q' -> { put('k'); i++ }
                c == 'y' -> { put('i'); i++ }
                c == 'w' -> { put('u'); i++ }
                else -> { put(c); i++ }
            }
        }
        return out.toString()
    }
}

/**
 * In-memory search index over the bundled city list. Holds only normalized keys
 * (English, French, Arabic per row, packed into one string) and a country index
 * per row; callers resolve the returned row numbers to full records.
 *
 * Matching tiers, best first: exact key, key prefix, substring anywhere in the
 * key (so "gaous" finds N'Gaous), then approximate substring with 1–2 typos.
 * Within a tier the [search] caller's preferred country wins, then the key
 * closest in length to the query.
 */
class CityIndex private constructor(
    private val keys: String,
    private val bounds: IntArray,
    private val rowCountry: ShortArray,
    private val countryNames: Array<Array<String>>,
    private val countryCodes: Array<String>,
) {
    val size: Int get() = rowCountry.size

    class Builder(countries: List<Pair<String, List<String>>>) {
        private val codes = countries.map { it.first.uppercase() }.toTypedArray()
        private val names = countries.map { (_, n) -> n.map(CityKey::of).filter { it.length >= 2 }.distinct().toTypedArray() }.toTypedArray()
        private val codeIdx = codes.withIndex().associate { (i, c) -> c to i.toShort() }
        private val sb = StringBuilder(4 shl 20)
        private var bounds = IntArray(1 shl 16)
        private var country = ShortArray(1 shl 14)
        private var n = 0

        fun add(en: String, fr: String, ar: String, countryCode: String) {
            if (3 * n + 4 > bounds.size) bounds = bounds.copyOf(bounds.size * 2)
            if (n + 1 > country.size) country = country.copyOf(country.size * 2)
            val ke = CityKey.of(en)
            val kf = CityKey.of(fr).takeIf { it != ke } ?: ""
            val ka = CityKey.of(ar)
            bounds[3 * n] = sb.length; sb.append(ke)
            bounds[3 * n + 1] = sb.length; sb.append(kf)
            bounds[3 * n + 2] = sb.length; sb.append(ka)
            country[n] = codeIdx[countryCode.uppercase()] ?: -1
            n++
        }

        fun build(): CityIndex {
            bounds[3 * n] = sb.length
            return CityIndex(sb.toString(), bounds.copyOf(3 * n + 1), country.copyOf(n), names, codes)
        }
    }

    fun countryIndex(code: String?): Int = code?.uppercase()?.let { c -> countryCodes.indexOf(c) } ?: -1
    fun rowCountry(row: Int): Int = rowCountry[row].toInt()

    /**
     * Finds rows matching [query]. A trailing country may narrow it, either after
     * a comma ("Oran, Algeria", "oran, dz") or as the last word(s) when they are a
     * full country name ("Annaba Algeria", "عنابة الجزائر"); if that yields
     * nothing the whole query is searched as a city name.
     */
    fun search(query: String, preferredCountry: Int = -1, limit: Int = 30): IntArray {
        val parts = query.split(',', '،', ';')
        if (parts.size >= 2) {
            val city = parts[0]
            val filter = countriesMatching(parts.drop(1).joinToString(" "), prefix = true)
            if (filter != null) find(city, filter, preferredCountry, limit).let { if (it.isNotEmpty()) return it }
            return find(city, null, preferredCountry, limit)
        }
        val words = query.trim().split(Regex("\\s+"))
        for (t in minOf(2, words.size - 1) downTo 1) {
            val filter = countriesMatching(words.takeLast(t).joinToString(" "), prefix = false) ?: continue
            find(words.dropLast(t).joinToString(" "), filter, preferredCountry, limit).let { if (it.isNotEmpty()) return it }
        }
        return find(query, null, preferredCountry, limit)
    }

    private fun countriesMatching(text: String, prefix: Boolean): BooleanArray? {
        val code = text.trim().uppercase()
        val k = CityKey.of(text)
        if (k.length < 2) return null
        val hit = BooleanArray(countryCodes.size)
        var any = false
        for (i in countryCodes.indices) {
            val m = (prefix && countryCodes[i] == code) ||
                countryNames[i].any { if (prefix) it.startsWith(k) else it == k }
            if (m) { hit[i] = true; any = true }
        }
        return if (any) hit else null
    }

    private fun find(text: String, filter: BooleanArray?, preferred: Int, limit: Int): IntArray {
        val q = CityKey.of(text)
        val m = q.length
        if (m < 2) return IntArray(0)
        val arabic = CityKey.isArabic(q)
        val n = size
        var hits = LongArray(64)
        var count = 0
        fun add(tier: Int, lenDiff: Int, row: Int) {
            if (count == hits.size) hits = hits.copyOf(count * 2)
            // Prefix and substring share a group so a home-country substring hit
            // ("gaous" → N'Gaous) outranks a foreign prefix hit (Gaucin).
            val group = when (tier) { 0 -> 0L; 1, 2 -> 1L; else -> tier - 1L }
            val sub = if (tier == 2) 1L else 0L
            val other = if (preferred >= 0 && rowCountry[row].toInt() != preferred) 1L else 0L
            hits[count++] = (group shl 40) or (other shl 39) or (sub shl 38) or
                (lenDiff.coerceIn(0, 127).toLong() shl 31) or row.toLong()
        }
        fun allowed(row: Int): Boolean {
            if (filter == null) return true
            val c = rowCountry[row].toInt()
            return c >= 0 && filter[c]
        }

        val matched = BooleanArray(n)
        for (row in 0 until n) {
            if (!allowed(row)) continue
            var best = Int.MAX_VALUE
            var diff = 0
            for (f in fieldsFor(arabic)) {
                val s = bounds[3 * row + f]
                val e = bounds[3 * row + f + 1]
                val len = e - s
                if (len < m) continue
                val tier = when {
                    !keys.regionMatches(s, q, 0, m) -> if (containsAt(s, e, q)) 2 else continue
                    len == m -> 0
                    else -> 1
                }
                if (tier < best || (tier == best && len - m < diff)) { best = tier; diff = len - m }
            }
            if (best != Int.MAX_VALUE) { add(best, diff, row); matched[row] = true }
        }

        val k = when { m < 4 -> 0; m < 7 -> 1; else -> 2 }
        if (count < limit && k > 0) {
            val col = IntArray(m + 1)
            for (row in 0 until n) {
                if (matched[row] || !allowed(row)) continue
                var best = Int.MAX_VALUE
                var diff = 0
                for (f in fieldsFor(arabic)) {
                    val s = bounds[3 * row + f]
                    val e = bounds[3 * row + f + 1]
                    if (e - s < m - k) continue
                    val d = approxSubstring(s, e, q, col)
                    if (d <= k && d < best) { best = d; diff = kotlin.math.abs(e - s - m) }
                }
                if (best != Int.MAX_VALUE) add(2 + best, diff, row)
            }
        }

        hits = hits.copyOf(count)
        hits.sort()
        return IntArray(minOf(limit, count)) { (hits[it] and 0x7FFFFFFFL).toInt() }
    }

    private fun fieldsFor(arabic: Boolean): IntArray = if (arabic) AR else LATIN

    private fun containsAt(s: Int, e: Int, q: String): Boolean {
        val first = q[0]
        for (p in s + 1..e - q.length) {
            if (keys[p] == first && keys.regionMatches(p, q, 0, q.length)) return true
        }
        return false
    }

    /** Smallest edit distance between [q] and any substring of keys[s, e) (Sellers). */
    private fun approxSubstring(s: Int, e: Int, q: String, col: IntArray): Int {
        val m = q.length
        for (i in 0..m) col[i] = i
        var best = m
        for (j in s until e) {
            val tc = keys[j]
            var diag = 0
            for (i in 1..m) {
                val up = col[i]
                val sub = if (q[i - 1] == tc) diag else diag + 1
                col[i] = minOf(sub, up + 1, col[i - 1] + 1)
                diag = up
            }
            if (col[m] < best) { best = col[m]; if (best == 0) break }
        }
        return best
    }

    private companion object {
        val LATIN = intArrayOf(0, 1)
        val AR = intArrayOf(2)
    }
}
