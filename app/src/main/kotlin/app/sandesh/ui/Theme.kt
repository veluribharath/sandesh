package app.sandesh.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sandesh.settings.Prefs
import app.sandesh.settings.ThemeMode

/*
 * Sandesh's look: Material 3, using the phone's wallpaper colours on Android 12+
 * and a calm teal-and-saffron palette elsewhere. Text is a little larger than
 * stock Material and grows further with the Text size setting.
 */

private val LightBrand = lightColorScheme(
    primary = Color(0xFF006A6A), onPrimary = Color.White,
    primaryContainer = Color(0xFF9CF1F0), onPrimaryContainer = Color(0xFF002020),
    secondary = Color(0xFF4A6363), onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCE8E7), onSecondaryContainer = Color(0xFF051F1F),
    tertiary = Color(0xFF8B5000), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDCBE), onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFFF4FBFA), onBackground = Color(0xFF161D1D),
    surface = Color(0xFFF4FBFA), onSurface = Color(0xFF161D1D),
    surfaceVariant = Color(0xFFDAE5E4), onSurfaceVariant = Color(0xFF3F4948),
    outline = Color(0xFF6F7979), outlineVariant = Color(0xFFBEC9C8),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEEF5F4),
    surfaceContainer = Color(0xFFE9EFEE), surfaceContainerHigh = Color(0xFFE3E9E9),
    surfaceContainerHighest = Color(0xFFDDE4E3),
)

private val DarkBrand = darkColorScheme(
    primary = Color(0xFF80D5D4), onPrimary = Color(0xFF003737),
    primaryContainer = Color(0xFF004F50), onPrimaryContainer = Color(0xFF9CF1F0),
    secondary = Color(0xFFB0CCCB), onSecondary = Color(0xFF1B3534),
    secondaryContainer = Color(0xFF324B4B), onSecondaryContainer = Color(0xFFCCE8E7),
    tertiary = Color(0xFFFFB870), onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF693C00), onTertiaryContainer = Color(0xFFFFDCBE),
    background = Color(0xFF0E1514), onBackground = Color(0xFFDDE4E3),
    surface = Color(0xFF0E1514), onSurface = Color(0xFFDDE4E3),
    surfaceVariant = Color(0xFF3F4948), onSurfaceVariant = Color(0xFFBEC9C8),
    outline = Color(0xFF889392), outlineVariant = Color(0xFF3F4948),
    surfaceContainerLowest = Color(0xFF090F0F), surfaceContainerLow = Color(0xFF161D1D),
    surfaceContainer = Color(0xFF1A2121), surfaceContainerHigh = Color(0xFF252B2B),
    surfaceContainerHighest = Color(0xFF303636),
)

/** Colours Material doesn't name: money in and out, and contact avatars. */
@Immutable
data class SandeshColors(
    val moneyIn: Color,
    val moneyOut: Color,
    val avatars: List<Pair<Color, Color>>, // background to text
)

private val LightExtra = SandeshColors(
    moneyIn = Color(0xFF1B7F3B),
    moneyOut = Color(0xFFC0392B),
    avatars = listOf(
        Color(0xFFFFDAD6) to Color(0xFF8C1D18), Color(0xFFFFDCBE) to Color(0xFF6B3B00),
        Color(0xFFF9E287) to Color(0xFF5A4700), Color(0xFFC3EFAD) to Color(0xFF1F5100),
        Color(0xFF9CF1F0) to Color(0xFF004F50), Color(0xFFD3E4FF) to Color(0xFF00468C),
        Color(0xFFE6DEFF) to Color(0xFF4A3B8F), Color(0xFFFFD8EC) to Color(0xFF7A2A5C),
    ),
)

private val DarkExtra = SandeshColors(
    moneyIn = Color(0xFF7DDB94),
    moneyOut = Color(0xFFFFB4A9),
    avatars = listOf(
        Color(0xFF8C1D18) to Color(0xFFFFDAD6), Color(0xFF6B3B00) to Color(0xFFFFDCBE),
        Color(0xFF5A4700) to Color(0xFFF9E287), Color(0xFF1F5100) to Color(0xFFC3EFAD),
        Color(0xFF004F50) to Color(0xFF9CF1F0), Color(0xFF00468C) to Color(0xFFD3E4FF),
        Color(0xFF4A3B8F) to Color(0xFFE6DEFF), Color(0xFF7A2A5C) to Color(0xFFFFD8EC),
    ),
)

val LocalSandeshColors = staticCompositionLocalOf { LightExtra }

private val base = Typography()
private val SandeshType = Typography(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.SemiBold),
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
    titleSmall = base.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = base.bodyLarge.copy(fontSize = 17.sp, lineHeight = 24.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = 0.15.sp),
    bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = base.labelLarge.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
    labelSmall = base.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
)

private val SandeshShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun isSandeshDark(prefs: Prefs = Prefs.get(LocalContext.current)): Boolean = when (prefs.themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun SandeshTheme(prefs: Prefs = Prefs.get(LocalContext.current), content: @Composable () -> Unit) {
    val dark = isSandeshDark(prefs)
    val colors: ColorScheme = when {
        prefs.dynamicColor && Build.VERSION.SDK_INT >= 31 -> {
            val ctx = LocalContext.current
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        dark -> DarkBrand
        else -> LightBrand
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalSandeshColors provides if (dark) DarkExtra else LightExtra,
        LocalDensity provides Density(density.density, density.fontScale * prefs.textSize.scale),
    ) {
        MaterialTheme(colorScheme = colors, typography = SandeshType, shapes = SandeshShapes, content = content)
    }
}
