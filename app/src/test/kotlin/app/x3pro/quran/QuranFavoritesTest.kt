package app.x3pro.quran

import app.x3pro.quran.QuranFavorites.FavSurah
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuranFavoritesTest {

    @Test fun idsRoundTripAndIgnoreGarbage() {
        assertEquals(listOf(3, 7, 12), QuranFavorites.parseIds(QuranFavorites.encodeIds(listOf(3, 7, 12))))
        assertEquals(listOf(5, 9), QuranFavorites.parseIds("5, x,,9,5,-2,0"))
        assertTrue(QuranFavorites.parseIds(null).isEmpty())
    }

    @Test fun surahsRoundTripAndRejectBadEntries() {
        val list = listOf(FavSurah(4, 11, 36), FavSurah(9, 2, 1))
        assertEquals(list, QuranFavorites.parseSurahs(QuranFavorites.encodeSurahs(list)))
        // wrong arity, surah out of 1..114, non-numbers, duplicates
        assertEquals(listOf(FavSurah(4, 11, 36)), QuranFavorites.parseSurahs("4:11:36,4:11,4:11:115,a:b:c,4:11:36"))
    }

    @Test fun toggleAddsFirstThenRemoves() {
        val a = QuranFavorites.toggledIds(listOf(1, 2), 3)
        assertEquals(listOf(3, 1, 2), a)
        assertEquals(listOf(3, 2), QuranFavorites.toggledIds(a, 1))

        val s = FavSurah(1, 1, 18)
        val withS = QuranFavorites.toggledSurahs(emptyList(), s)
        assertEquals(listOf(s), withS)
        assertTrue(QuranFavorites.toggledSurahs(withS, s).isEmpty())
    }

    @Test fun listIsCapped() {
        val many = (1..300).toList()
        assertEquals(200, QuranFavorites.toggledIds(many, 999).size)
        assertEquals(999, QuranFavorites.toggledIds(many, 999).first())
    }
}
