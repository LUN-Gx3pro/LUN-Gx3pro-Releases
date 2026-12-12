package app.x3pro.i18n

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import app.x3pro.R

/**
 * Typefaces for the current language: Cairo when the app is in Arabic, the
 * system font otherwise. Use these instead of Typeface.DEFAULT / DEFAULT_BOLD
 * for any text the user reads (phone screens and car screens alike).
 */
object AppFonts {
    private fun cairo(c: Context, res: Int): Typeface =
        ResourcesCompat.getFont(c, res) ?: Typeface.DEFAULT

    fun regular(c: Context): Typeface =
        if (AppLanguage.isArabic(c)) cairo(c, R.font.cairo_regular) else Typeface.DEFAULT

    fun semibold(c: Context): Typeface =
        if (AppLanguage.isArabic(c)) cairo(c, R.font.cairo_semibold) else Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun bold(c: Context): Typeface =
        if (AppLanguage.isArabic(c)) cairo(c, R.font.cairo_bold) else Typeface.DEFAULT_BOLD

    /** Heaviest weight, for big numerals like the car clock. */
    fun black(c: Context): Typeface =
        if (AppLanguage.isArabic(c)) cairo(c, R.font.cairo_black) else Typeface.create("sans-serif-black", Typeface.NORMAL)

    /** Thin display weight; Cairo has no light cut here, so Arabic falls back to regular. */
    fun light(c: Context): Typeface =
        if (AppLanguage.isArabic(c)) cairo(c, R.font.cairo_regular) else Typeface.create("sans-serif-light", Typeface.NORMAL)

    /** Compose font family for the current language. */
    fun composeFamily(c: Context): FontFamily =
        if (AppLanguage.isArabic(c)) FontFamily(
            Font(R.font.cairo_regular, FontWeight.Normal),
            Font(R.font.cairo_semibold, FontWeight.Medium),
            Font(R.font.cairo_semibold, FontWeight.SemiBold),
            Font(R.font.cairo_bold, FontWeight.Bold),
            Font(R.font.cairo_black, FontWeight.Black),
        ) else FontFamily.Default
}
