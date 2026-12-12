package app.x3pro.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

class CityIndexTest {
    private data class Row(val en: String, val ar: String, val fr: String, val cc: String)

    /** The real bundled list (`assets/prayer/`), loaded the same way PrayerCityDb does. */
    private val real: Pair<CityIndex, List<Row>> by lazy {
        val dir = File("src/main/assets/prayer")
        val countries = File(dir, "countries.tsv").readLines().map { it.split('\t') }
            .filter { it.size >= 4 }.map { it[0] to listOf(it[1], it[2], it[3]) }
        val b = CityIndex.Builder(countries)
        val rows = ArrayList<Row>()
        GZIPInputStream(File(dir, "cities.bin").inputStream()).bufferedReader().forEachLine { l ->
            val f = l.split('\t')
            if (f.size >= 8) {
                b.add(en = f[0], fr = f[2], ar = f[1], countryCode = f[5])
                rows += Row(f[0], f[1], f[2], f[5])
            }
        }
        b.build() to rows
    }

    private fun top(q: String, n: Int = 5, preferred: String? = null): List<Row> {
        val (idx, rows) = real
        return idx.search(q, idx.countryIndex(preferred)).take(n).map { rows[it] }
    }

    private fun assertFindsNgaous(q: String) {
        val got = top(q, 5, preferred = "DZ")
        assertTrue("\"$q\" -> $got", got.any { it.en == "N'Gaous" && it.cc == "DZ" })
    }

    @Test fun keyIgnoresApostrophesCaseAndAccents() {
        assertEquals(CityKey.of("N'Gaous"), CityKey.of("ngaous"))
        assertEquals(CityKey.of("Sétif"), CityKey.of("setif"))
        assertEquals(CityKey.of("Djelfa"), CityKey.of("Jelfa"))
        assertEquals(CityKey.of("Ouargla"), CityKey.of("Wargla"))
        assertEquals(CityKey.of("Annaba"), CityKey.of("Anaba"))
    }

    @Test fun arabicKeyNormalizesLetterVariants() {
        assertEquals(CityKey.of("الأغواط"), CityKey.of("الاغواط"))
        assertEquals(CityKey.of("قسنطينة"), CityKey.of("قسنطينه"))
        assertEquals(CityKey.of("سطيف‎"), CityKey.of("سطيف"))
        assertEquals(CityKey.of("الجزائر"), CityKey.of("جزائر"))
        assertEquals(CityKey.of("مُعَسْكَر"), CityKey.of("معسكر"))
    }

    @Test fun findsNgaousFromAllSpellings() {
        listOf("N'Gaous", "ngaous", "NGAOUS", "ngaou", "gaous", "ngaus", "نقاوس", "نقاو").forEach(::assertFindsNgaous)
        assertEquals("N'Gaous", top("gaous", 1, "DZ").first().en)
    }

    @Test fun findsCommonCitiesAcrossScriptsAndTypos() {
        assertEquals("Algiers", top("الجزائر", 1, "DZ").first().en)
        assertTrue(top("constantine", 5, "DZ").any { it.en == "Constantine" && it.cc == "DZ" })
        assertTrue(top("costantine", 5, "DZ").any { it.en == "Constantine" && it.cc == "DZ" })
        assertTrue(top("قسنطينة", 5, "DZ").any { it.en == "Constantine" && it.cc == "DZ" })
        assertTrue(top("casablanca").any { it.en == "Casablanca" && it.cc == "MA" })
        assertTrue(top("الدار البيضاء").any { it.cc == "MA" })
    }

    @Test fun trailingCountryNarrowsResults() {
        assertTrue(top("oran, dz", 10).all { it.cc == "DZ" })
        assertTrue(top("paris france", 10).all { it.cc == "FR" })
        assertEquals("FR", top("paris", 1, "FR").first().cc)
    }

    @Test fun searchIsFastEnough() {
        real // build first
        val t0 = System.nanoTime()
        listOf("ngaous", "gaous", "ngaus", "نقاوس", "constantine", "costantine").forEach { top(it) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("6 searches took ${ms}ms", ms < 3000)
    }
}
