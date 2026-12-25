package com.riyadm.BattNavo.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.data.ThemeMode

val LightColors = lightColorScheme(
    primary = Color(0xFF0A6463), onPrimary = Color.White,
    primaryContainer = Color(0xFFBDEBE6), onPrimaryContainer = Color(0xFF00302F),
    secondary = Color(0xFF4A6362), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD0E6E3), onSecondaryContainer = Color(0xFF0B1F1E),
    tertiary = Color(0xFFAD4315), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDBCD), onTertiaryContainer = Color(0xFF3A0B00),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF1F6F5), onBackground = Color(0xFF131D1D),
    surface = Color(0xFFF1F6F5), onSurface = Color(0xFF131D1D),
    surfaceVariant = Color(0xFFDCE6E4), onSurfaceVariant = Color(0xFF435453),
    outline = Color(0xFF6D7E7B), outlineVariant = Color(0xFFC5D2CF),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFCFEFD),
    surfaceContainer = Color(0xFFE9F0EE), surfaceContainerHigh = Color(0xFFE1EAE8), surfaceContainerHighest = Color(0xFFD9E3E1),
    inverseSurface = Color(0xFF283332), inverseOnSurface = Color(0xFFECF2F0), inversePrimary = Color(0xFF7FD6CD),
)

val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD6CD), onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF00504E), onPrimaryContainer = Color(0xFFBDEBE6),
    secondary = Color(0xFFB1CCC9), onSecondary = Color(0xFF1C3534),
    secondaryContainer = Color(0xFF2C4443), onSecondaryContainer = Color(0xFFD0E6E3),
    tertiary = Color(0xFFFFB597), onTertiary = Color(0xFF591D00),
    tertiaryContainer = Color(0xFF7A2E0E), onTertiaryContainer = Color(0xFFFFDBCD),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18), onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF0C1515), onBackground = Color(0xFFDEE6E4),
    surface = Color(0xFF0C1515), onSurface = Color(0xFFDEE6E4),
    surfaceVariant = Color(0xFF2B3938), onSurfaceVariant = Color(0xFFABBBB8),
    outline = Color(0xFF7C8D8A), outlineVariant = Color(0xFF344240),
    surfaceContainerLowest = Color(0xFF070F0F), surfaceContainerLow = Color(0xFF142020),
    surfaceContainer = Color(0xFF182525), surfaceContainerHigh = Color(0xFF202E2E), surfaceContainerHighest = Color(0xFF2A3939),
    inverseSurface = Color(0xFFDEE6E4), inverseOnSurface = Color(0xFF283332), inversePrimary = Color(0xFF0A6463),
)

private fun androidx.compose.material3.ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0B1111),
    surfaceContainer = Color(0xFF0F1616), surfaceContainerHigh = Color(0xFF182121), surfaceContainerHighest = Color(0xFF222D2D),
)

/** Colours with a fixed meaning. They stay the same when wallpaper colours are on. */
@Immutable
data class Tones(val charge: Color, val drain: Color, val sleep: Color, val heat: Color, val warnBg: Color, val onWarnBg: Color)

private val LightTones = Tones(Color(0xFF1B7A4B), Color(0xFFB8501B), Color(0xFF4A5FC1), Color(0xFFB3261E), Color(0xFFFFE6D6), Color(0xFF4A1C05))
private val DarkTones = Tones(Color(0xFF72D79C), Color(0xFFFFA06F), Color(0xFFABB8FF), Color(0xFFFF8A80), Color(0xFF45240F), Color(0xFFFFDCC8))

val LocalTones = staticCompositionLocalOf { LightTones }
val LocalDark = staticCompositionLocalOf { false }

private val Barlow = FontFamily(Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold))

/** Instrument-style figures. Digits share one width so live values do not jitter. */
object Figures {
    private fun style(size: Int, w: FontWeight = FontWeight.SemiBold) =
        TextStyle(fontFamily = Barlow, fontWeight = w, fontSize = size.sp, lineHeight = (size * 1.12).sp, fontFeatureSettings = "tnum")
    val hero = style(68)
    val large = style(34)
    val medium = style(24)
    val small = style(18)
    val row = style(16, FontWeight.Medium)
}

private val Type = Typography().let { t ->
    fun TextStyle.head() = copy(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    t.copy(
        headlineLarge = t.headlineLarge.head(), headlineMedium = t.headlineMedium.head(), headlineSmall = t.headlineSmall.head(),
        titleLarge = t.titleLarge.head(), titleMedium = t.titleMedium.head().copy(fontSize = 18.sp),
    )
}

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun BattNavoTheme(mode: ThemeMode, dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        else -> true
    }
    val context = LocalContext.current
    val base = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(LocalTones provides if (dark) DarkTones else LightTones, LocalDark provides dark) {
        MaterialTheme(colorScheme = if (mode == ThemeMode.AMOLED) base.black() else base, typography = Type, shapes = AppShapes, content = content)
    }
}
