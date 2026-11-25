package com.redonecollective.sitr.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.redonecollective.sitr.R

/*
 * Signals in the Room brand palette, taken from the field guide cover.
 * Brand blue is the cover's spine and rule, Sky is its light grid squares,
 * Ink is the title black, Grid is the empty grid cells.
 */
val BrandBlue = Color(0xFF2978D5)
val BrandBlueBright = Color(0xFF5B9BE6)
val BrandMid = Color(0xFF71A0DB)
val BrandSky = Color(0xFF9DC2ED)
val BrandInk = Color(0xFF0B0B0B)
val BrandGrid = Color(0xFFEDEDED)
val BrandPaper = Color(0xFFFFFFFF)

/** Header "healthy" tone. Kept under the old name so existing screens pick up the brand. */
val Phosphor = BrandBlueBright
/** Live Wi-Fi and Bluetooth icons while the scan is on Battery saver. */
val BatterySaverYellow = Color(0xFFFFC857)
/** Checked switch / slider fill. */
val PhosphorActive = BrandBlue
val Amber = Color(0xFFFFB020)
val SignalRed = Color(0xFFFF3D5A)
/** Secondary accent (map "you" dot, info ink). */
val Cyan = BrandSky
val Night = BrandInk
val Panel = Color(0xFF141619)
val Panel2 = Color(0xFF1C1F24)

private val DarkColors = darkColorScheme(
    primary = BrandBlueBright,
    onPrimary = Color(0xFF04172E),
    primaryContainer = Color(0xFF12304F),
    onPrimaryContainer = Color(0xFFCFE1F7),
    secondary = Amber,
    onSecondary = Color(0xFF2A1A00),
    tertiary = BrandSky,
    background = Night,
    onBackground = BrandGrid,
    surface = Panel,
    onSurface = BrandGrid,
    surfaceVariant = Panel2,
    onSurfaceVariant = Color(0xFFA3ABB5),
    outline = Color(0xFF2C3138),
    error = SignalRed,
)

/**
 * Red-on-black field display. Background stays dark; chrome and accents
 * are red ramps. Used only while Settings → Night mode is on.
 */
private val NightColors = darkColorScheme(
    primary = Color(0xFFFF5A5A),
    onPrimary = Color(0xFF2A0808),
    primaryContainer = Color(0xFF3A1212),
    onPrimaryContainer = Color(0xFFFF8A8A),
    secondary = Color(0xFFE07070),
    onSecondary = Color(0xFF2A0808),
    tertiary = Color(0xFFCC6666),
    background = Color(0xFF0B0808),
    onBackground = Color(0xFFFFC9C9),
    surface = Color(0xFF161010),
    onSurface = Color(0xFFFFC9C9),
    surfaceVariant = Color(0xFF1E1414),
    onSurfaceVariant = Color(0xFFC48A8A),
    outline = Color(0xFF5A3030),
    error = Color(0xFFFF7A7A),
)

/** The cover itself: white paper, black ink, brand blue. Not used until screens are checked in light. */
private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = BrandPaper,
    primaryContainer = Color(0xFFDCE9F9),
    onPrimaryContainer = Color(0xFF0E3A6B),
    secondary = Color(0xFF9A6400),
    tertiary = BrandMid,
    background = BrandPaper,
    onBackground = BrandInk,
    surface = BrandPaper,
    onSurface = BrandInk,
    surfaceVariant = Color(0xFFF4F4F4),
    onSurfaceVariant = Color(0xFF4A4F55),
    outline = BrandGrid,
    error = Color(0xFFB00020),
)

/** Inter: the open-licensed (OFL) grotesk closest to the cover type. */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
    Font(R.font.inter_extrabold, FontWeight.ExtraBold),
)

private val base = Typography()

/** Heavy, tight headings like the cover title; plain Inter for body text. */
private val BrandTypography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp),
    displayMedium = base.displayMedium.copy(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp),
    displaySmall = base.displaySmall.copy(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp),
    headlineLarge = base.headlineLarge.copy(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp),
    headlineMedium = base.headlineMedium.copy(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = Inter, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = base.titleLarge.copy(fontFamily = Inter, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = base.titleMedium.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(fontFamily = Inter),
    bodyMedium = base.bodyMedium.copy(fontFamily = Inter),
    bodySmall = base.bodySmall.copy(fontFamily = Inter),
    labelLarge = base.labelLarge.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
    // Small caps-style labels, like "TSCM FIELD TRAINING SERIES" on the cover.
    labelMedium = base.labelMedium.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
    labelSmall = base.labelSmall.copy(fontFamily = Inter, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp),
)

val Mono = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    letterSpacing = 0.3.sp,
)

@Composable
fun SitrTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    nightMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scheme = when {
        nightMode -> NightColors
        darkTheme -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(LocalNightMode provides nightMode) {
        MaterialTheme(
            colorScheme = scheme,
            typography = BrandTypography,
            content = content,
        )
    }
}
