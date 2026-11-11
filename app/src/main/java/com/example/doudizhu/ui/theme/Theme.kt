package com.example.doudizhu.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 两套皮肤：CLASSIC 传统写实（赌场绿绒）/ MODERN 简洁现代（清爽蓝）。
 * 均支持暗黑模式。
 */
enum class ThemeStyle { CLASSIC, MODERN }

private val ClassicLight = lightColorScheme(
    primary = Color(0xFF119150),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFFC98A1E),
    onSecondary = Color(0xFF332400),
    background = Color(0xFFEAF6EE),
    onBackground = Color(0xFF0E3A24),
    surface = Color(0xFFF2FAF4),
    onSurface = Color(0xFF0E3A24),
    surfaceVariant = Color(0xFFD7EBDD),
    onSurfaceVariant = Color(0xFF2F6B47),
    outline = Color(0xFF9CC6AC)
)

private val ClassicDark = darkColorScheme(
    primary = Color(0xFF3FB873),
    onPrimary = Color(0xFF06231A),
    secondary = Color(0xFFE8C25A),
    onSecondary = Color(0xFF2A1F00),
    background = Color(0xFF0E3A24),
    onBackground = Color(0xFFEAF7EF),
    surface = Color(0xFF144A2D),
    onSurface = Color(0xFFEAF7EF),
    surfaceVariant = Color(0xFF1C5A39),
    onSurfaceVariant = Color(0xFFCDEBD9),
    outline = Color(0xFF2F7A53)
)

private val ModernLight = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF0EA5A4),
    background = Color(0xFFF4F7FB),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE8EEF6),
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A)
)

private val ModernDark = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0B1220),
    secondary = Color(0xFF2DD4BF),
    background = Color(0xFF0B1220),
    surface = Color(0xFF121B2E),
    surfaceVariant = Color(0xFF1B2740),
    onBackground = Color(0xFFE6EDF7),
    onSurface = Color(0xFFE6EDF7)
)

@Composable
fun DdzTheme(
    style: ThemeStyle,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = when (style) {
        ThemeStyle.CLASSIC -> if (darkTheme) ClassicDark else ClassicLight
        ThemeStyle.MODERN -> if (darkTheme) ModernDark else ModernLight
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
