package app.mahdi.daftar.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.mahdi.daftar.R

val Paper = Color(0xFFF4EFE6)
val Ink = Color(0xFF1D1B18)
val Vermilion = Color(0xFFAE3A1F)
val PaperDark = Color(0xFF171512)
val InkDark = Color(0xFFF0E9DC)
val VermilionDark = Color(0xFFE0684A)

val Amiri = FontFamily(Font(R.font.amiri_regular), Font(R.font.amiri_bold, FontWeight.Bold))
val Vazir = FontFamily(
    Font(R.font.vazirmatn_regular), Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_bold, FontWeight.Bold))

private val LightColors = lightColorScheme(
    primary = Vermilion, onPrimary = Color.White,
    primaryContainer = Color(0xFFF3D9CF), onPrimaryContainer = Ink,
    secondary = Color(0xFF5C554B), onSecondary = Color.White,
    background = Paper, onBackground = Ink,
    surface = Color(0xFFFBF8F1), onSurface = Ink,
    surfaceVariant = Color(0xFFECE4D4), onSurfaceVariant = Color(0xFF4A443B),
    outline = Color(0xFFB9AE99), outlineVariant = Color(0xFFD8CFBB),
    error = Color(0xFF9E2B1B), onError = Color.White
)
private val DarkColors = darkColorScheme(
    primary = VermilionDark, onPrimary = Color(0xFF2A0E06),
    primaryContainer = Color(0xFF5A2415), onPrimaryContainer = InkDark,
    secondary = Color(0xFFC9BFA9), onSecondary = Ink,
    background = PaperDark, onBackground = InkDark,
    surface = Color(0xFF211E1A), onSurface = InkDark,
    surfaceVariant = Color(0xFF2E2A24), onSurfaceVariant = Color(0xFFD8CFBB),
    outline = Color(0xFF6E6455), outlineVariant = Color(0xFF403A31),
    error = Color(0xFFF0A08F), onError = Color(0xFF3A0E06)
)

private fun typography() = Typography(
    displayLarge = TextStyle(fontFamily = Amiri, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 52.sp),
    headlineLarge = TextStyle(fontFamily = Amiri, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 42.sp),
    headlineMedium = TextStyle(fontFamily = Amiri, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontFamily = Amiri, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 30.sp),
    titleMedium = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Medium, fontSize = 12.sp)
)

@Composable
fun DaftarTheme(themePref: String, content: @Composable () -> Unit) {
    val dark = when (themePref) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors,
        typography = typography(), content = content)
}

/** Colours for file kinds, kept inside the Nevisa palette (ink-stamp tones). */
object KindColors {
    val Word = Color(0xFF2F4E7A)     // indigo ink
    val Sheet = Color(0xFF2F6B45)    // green ink
    val Slides = Vermilion           // vermilion seal
    val Other = Color(0xFF5C554B)
}
