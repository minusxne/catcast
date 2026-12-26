package dev.minusone.catcast.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Pastel blue; catcast manager is the same in red. Errors are amber in both.
private val darkColors = darkColorScheme(
    primary = Color(0xFF9CC3F5), onPrimary = Color(0xFF0F2540),
    primaryContainer = Color(0xFF25364F), onPrimaryContainer = Color(0xFFD6E6FC),
    secondary = Color(0xFF9CC3F5), onSecondary = Color(0xFF0F2540),
    secondaryContainer = Color(0xFF25364F), onSecondaryContainer = Color(0xFFD6E6FC),
    background = Color(0xFF101318), onBackground = Color(0xFFE6EAF0),
    surface = Color(0xFF101318), onSurface = Color(0xFFE6EAF0), onSurfaceVariant = Color(0xFF9AA3B0),
    surfaceContainerLowest = Color(0xFF0B0E12), surfaceContainerLow = Color(0xFF161A20), surfaceContainer = Color(0xFF1B2028),
    surfaceContainerHigh = Color(0xFF252B35), surfaceContainerHighest = Color(0xFF2F3642),
    outline = Color(0xFF667080), outlineVariant = Color(0xFF29303A),
    error = Color(0xFFFFB870), onError = Color(0xFF452600), errorContainer = Color(0xFF40301C), onErrorContainer = Color(0xFFFFDDB8),
)

private val lightColors = lightColorScheme(
    primary = Color(0xFF3A71B5), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E8FC), onPrimaryContainer = Color(0xFF12315A),
    secondary = Color(0xFF3A71B5), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E8FC), onSecondaryContainer = Color(0xFF12315A),
    background = Color(0xFFF3F7FC), onBackground = Color(0xFF181C22),
    surface = Color(0xFFF3F7FC), onSurface = Color(0xFF181C22), onSurfaceVariant = Color(0xFF58616E),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFFFFFF), surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEAF1FA), surfaceContainerHighest = Color(0xFFDEE6F0),
    outline = Color(0xFF838D9A), outlineVariant = Color(0xFFDEE5EE),
    error = Color(0xFF955800), onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFFFE7C7), onErrorContainer = Color(0xFF4A2A00),
)

private val type = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.5.sp, lineHeight = 15.sp, fontFeatureSettings = "tnum"),
)

@Composable
fun CatcastTheme(dark: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) darkColors else lightColors, typography = type, content = content)
