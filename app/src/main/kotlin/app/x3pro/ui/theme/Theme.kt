package app.x3pro.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.x3pro.i18n.AppFonts

// Neutral graphite palette: no hue in the surfaces, off-white as the one
// emphasis colour, and colour reserved for connection state only.
internal val Accent = Color(0xFFEDEDEF)
internal val OnAccent = Color(0xFF121214)
internal val BgBase = Color(0xFF0E0E10)
internal val SurfaceCard = Color(0xFF18181B)
internal val SurfaceCardHi = Color(0xFF232327)
internal val OutlineSubtle = Color(0xFF2C2C31)
internal val TextHi = Color(0xFFEDEDEF)
internal val TextLo = Color(0xFF9A9AA1)

internal val Positive = Color(0xFF5FB98A)
internal val Caution = Color(0xFFD9A54A)
internal val Danger = Color(0xFFE0645E)

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    primaryContainer = SurfaceCardHi,
    onPrimaryContainer = TextHi,
    secondary = TextLo,
    onSecondary = OnAccent,
    secondaryContainer = SurfaceCardHi,
    onSecondaryContainer = TextHi,
    tertiary = TextLo,
    background = BgBase,
    onBackground = TextHi,
    surface = BgBase,
    onSurface = TextHi,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextLo,
    surfaceTint = Color.Transparent,
    outline = OutlineSubtle,
    outlineVariant = OutlineSubtle,
    error = Danger,
)

/** App typography in [family] (Cairo in Arabic, the system font otherwise). */
private fun appTypography(family: FontFamily): Typography {
    val base = Typography()
    return Typography(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, letterSpacing = (-0.3).sp),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 16.sp),
        titleSmall = base.titleSmall.copy(fontFamily = family),
        bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 14.sp, letterSpacing = 0.1.sp),
        bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
        labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family),
    )
}

@Composable
fun X3ProTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
        }
    }
    val context = LocalContext.current
    val typography = remember(context) { appTypography(AppFonts.composeFamily(context)) }
    MaterialTheme(colorScheme = DarkColors, typography = typography, content = content)
}
