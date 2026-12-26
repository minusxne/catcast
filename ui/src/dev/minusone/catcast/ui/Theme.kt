package dev.minusone.catcast.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// The cat's four colours. Blue is the only one used for controls; the others just say something.
val CatBlue = Color(0xFF7CACF8)
val CatGreen = Color(0xFF5BB974)
val CatYellow = Color(0xFFFBBC04)

private val colors = darkColorScheme(
    primary = CatBlue,
    onPrimary = Color(0xFF0B1B33),
    secondary = CatBlue,
    secondaryContainer = Color(0xFF26324A),
    onSecondaryContainer = Color(0xFFD6E3FF),
    background = Color(0xFF111214),
    onBackground = Color(0xFFE8E9EC),
    surface = Color(0xFF111214),
    onSurface = Color(0xFFE8E9EC),
    onSurfaceVariant = Color(0xFF9CA0A8),
    surfaceContainerLow = Color(0xFF17181B),
    surfaceContainer = Color(0xFF1C1E22),
    surfaceContainerHigh = Color(0xFF26282D),
    surfaceContainerHighest = Color(0xFF303339),
    outline = Color(0xFF4A4E56),
    outlineVariant = Color(0xFF2A2C31),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF3B1F1E),
    onErrorContainer = Color(0xFFFFDAD6),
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
fun CatcastTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, typography = type, content = content)
