package com.bor_devs.shoplist.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.bor_devs.shoplist.domain.ThemeMode

// ===== Haul brand palette — Light + Dark only =====
private val BrandGreen = Color(0xFF10B981)      // accent / primary
private val MintInk = Color(0xFF06231A)         // text/icon on accent
private val Amber = Color(0xFFF5B700)           // auto-clean accent

private val LightColors = lightColorScheme(
    primary = Color(0xFF007551),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF6EB),
    onPrimaryContainer = Color(0xFF075638),
    secondaryContainer = Color(0xFFE0F4EB),
    onSecondaryContainer = Color(0xFF124735),
    surfaceContainerLow = Color(0xFFFBFCFA),
    surfaceContainerHigh = Color(0xFFF4F7F4),
    surfaceContainerHighest = Color(0xFFEDF2EF),
    secondary = Color(0xFF3B82F6),
    tertiary = Amber,
    background = Color(0xFFF6F7F3),
    onBackground = Color(0xFF0E1B16),
    surface = Color.White,
    onSurface = Color(0xFF0E1B16),
    surfaceVariant = Color(0xFFEEF1ED),
    onSurfaceVariant = Color(0xFF53665B),
    outline = Color(0xFFD8DED7),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF63E4B0),
    onPrimary = MintInk,
    primaryContainer = Color(0xFF153C30),
    onPrimaryContainer = Color(0xFFEAF2EC),
    secondaryContainer = Color(0xFF143D30),
    onSecondaryContainer = Color(0xFFB7F6DF),
    surfaceContainerLow = Color(0xFF13261F),
    surfaceContainerHigh = Color(0xFF142D24),
    surfaceContainerHighest = Color(0xFF17362B),
    secondary = Color(0xFF60A5FA),
    tertiary = Amber,
    background = Color(0xFF0A1512),
    onBackground = Color(0xFFEAF2EC),
    surface = Color(0xFF13261F),
    onSurface = Color(0xFFEAF2EC),
    surfaceVariant = Color(0xFF0E1D17),
    onSurfaceVariant = Color(0xFFA8BDB3),
    outline = Color(0x14FFFFFF),
)

@Composable
fun ShoppingListTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    // Haul ships Light + Dark only. Any legacy AMOLED/AUTO value falls back to
    // the system preference; AMOLED and Material-You dynamic color are removed.
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        else -> systemDark
    }

    val colorScheme = if (dark) DarkColors else LightColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            window.navigationBarColor = colorScheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialTheme(colorScheme = colorScheme, typography = AppTypography, content = content)
}

// Soft app background gradient: very light mint → off-white cream (light),
// subtle dark green (dark).
private val LightBg = listOf(Color(0xFFF7FBF8), Color(0xFFFBFCFA))
private val DarkBg = listOf(Color(0xFF0C1B15), Color(0xFF0A1512))

/** Brand background brush for the app shell (theme-aware). */
@Composable
fun haulBackgroundBrush(): Brush {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return Brush.verticalGradient(if (dark) DarkBg else LightBg)
}

/** High-contrast Switch colors so the on/off state is clearly visible in both themes. */
@Composable
fun haulSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    checkedBorderColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
)
