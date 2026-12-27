package com.lucasrennok.cleaner.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.lucasrennok.cleaner.core.settings.Accent
import com.lucasrennok.cleaner.core.settings.ThemeMode

private class Tones(val onDark: Color, val darkContainer: Color, val onLight: Color, val lightContainer: Color)

private val TONES = mapOf(
    Accent.TEAL to Tones(Color(0xFF5AD1B8), Color(0xFF17433A), Color(0xFF006B5A), Color(0xFFC4EFE4)),
    Accent.BLUE to Tones(Color(0xFF8AB8FF), Color(0xFF1D3A63), Color(0xFF1F5CAD), Color(0xFFD6E4FF)),
    Accent.PURPLE to Tones(Color(0xFFCDB4FF), Color(0xFF42306B), Color(0xFF6A46B0), Color(0xFFE9DDFF)),
    Accent.ORANGE to Tones(Color(0xFFFFB77C), Color(0xFF5A3413), Color(0xFF94500C), Color(0xFFFFDCC2))
)

object StatusColors {
    val warningDark = Color(0xFFF2C261)
    val warningLight = Color(0xFF7A5600)
}

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun CleanerTheme(mode: ThemeMode, accent: Accent, content: @Composable () -> Unit) {
    val tones = TONES.getValue(accent)
    val colors = if (isDark(mode)) {
        darkColorScheme(
            primary = tones.onDark, onPrimary = Color(0xFF0F1413), primaryContainer = tones.darkContainer, onPrimaryContainer = Color(0xFFE6F0ED),
            secondary = tones.onDark, onSecondary = Color(0xFF0F1413), secondaryContainer = tones.darkContainer, onSecondaryContainer = Color(0xFFE6F0ED),
            tertiary = StatusColors.warningDark, background = Color(0xFF0F1413), onBackground = Color(0xFFE3E9E7), surface = Color(0xFF0F1413), onSurface = Color(0xFFE3E9E7),
            surfaceVariant = Color(0xFF26302D), onSurfaceVariant = Color(0xFFACB8B4), surfaceContainerLowest = Color(0xFF0B0F0E), surfaceContainerLow = Color(0xFF151C1A),
            surfaceContainer = Color(0xFF18201E), surfaceContainerHigh = Color(0xFF1E2725), surfaceContainerHighest = Color(0xFF26302D),
            outline = Color(0xFF66736F), outlineVariant = Color(0xFF2E3936), error = Color(0xFFFF9B8F), onError = Color(0xFF2B0805)
        )
    } else {
        lightColorScheme(
            primary = tones.onLight, onPrimary = Color.White, primaryContainer = tones.lightContainer, onPrimaryContainer = Color(0xFF14201D),
            secondary = tones.onLight, onSecondary = Color.White, secondaryContainer = tones.lightContainer, onSecondaryContainer = Color(0xFF14201D),
            tertiary = StatusColors.warningLight, background = Color(0xFFF6F8F7), onBackground = Color(0xFF17201E), surface = Color(0xFFF6F8F7), onSurface = Color(0xFF17201E),
            surfaceVariant = Color(0xFFE1E8E5), onSurfaceVariant = Color(0xFF4B5854), surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
            surfaceContainer = Color(0xFFEDF1EF), surfaceContainerHigh = Color(0xFFE7ECEA), surfaceContainerHighest = Color(0xFFE1E8E5),
            outline = Color(0xFF75827E), outlineVariant = Color(0xFFD3DBD8), error = Color(0xFFB3261E), onError = Color.White
        )
    }
    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp)),
        content = content
    )
}
