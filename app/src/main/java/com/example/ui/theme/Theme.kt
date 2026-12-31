package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val AsmitDarkColorScheme = darkColorScheme(
    primary = ElectricPurple,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2B184B),
    onPrimaryContainer = Color(0xFFE9D5FF),
    secondary = ElectricBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF13274E),
    onSecondaryContainer = Color(0xFFBFDBFE),
    tertiary = CyberCyan,
    onTertiary = VoidBlack,
    tertiaryContainer = Color(0xFF0E3342),
    onTertiaryContainer = Color(0xFFCFFAFE),
    background = VoidBlack,
    onBackground = SilverText,
    surface = DeepNavy,
    onSurface = SilverText,
    surfaceVariant = NavySurface,
    onSurfaceVariant = MutedSlate,
    surfaceContainerLowest = VoidBlack,
    surfaceContainerLow = DeepNavy,
    surfaceContainer = NavySurface,
    surfaceContainerHigh = NavyElevated,
    surfaceContainerHighest = Color(0xFF1D2844),
    outline = NavyBorder,
    outlineVariant = NavyBorderSubtle,
    error = CrimsonLive,
    onError = Color.White,
    errorContainer = Color(0xFF3E1318),
    onErrorContainer = Color(0xFFFECACA)
)

val AsmitShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun AsmitTheme(
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = AsmitDarkColorScheme,
        typography = Typography,
        shapes = AsmitShapes,
        content = content
    )
}
