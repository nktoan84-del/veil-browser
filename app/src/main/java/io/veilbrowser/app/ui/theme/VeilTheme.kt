package io.veilbrowser.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import io.veilbrowser.app.model.ThemeMode

val VeilSky = Color(0xFF38BDF8)
val VeilSkyDark = Color(0xFF0284C7)
val VeilEmerald = Color(0xFF34D399)
val VeilAmber = Color(0xFFFBBF24)
val VeilRose = Color(0xFFFB7185)

private val DarkColors = darkColorScheme(
    primary = VeilSky,
    onPrimary = Color(0xFF07131A),
    primaryContainer = Color(0xFF102A3A),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = VeilEmerald,
    onSecondary = Color(0xFF052016),
    background = Color(0xFF0E1116),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF161B22),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF21262D),
    onSurfaceVariant = Color(0xFF9BA7B4),
    outline = Color(0xFF30363D),
    error = VeilRose,
    onError = Color(0xFF2B0710)
)

private val LightColors = lightColorScheme(
    primary = VeilSkyDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    error = Color(0xFFDC2626),
    onError = Color.White
)

@Composable
fun VeilTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    MaterialTheme(
        colorScheme = if (useDark) DarkColors else LightColors,
        content = content
    )
}
