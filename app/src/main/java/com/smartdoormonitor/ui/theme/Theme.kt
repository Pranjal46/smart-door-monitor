package com.smartdoormonitor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object MonitorColors {
    val PureBlack = Color(0xFF000000)
    val SurfaceDark = Color(0xFF0F1419)
    val SurfaceCard = Color(0xFF161D26)
    val SurfaceElevated = Color(0xFF1E2733)
    val BorderSubtle = Color(0xFF2B3645)

    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)

    val AccentBlue = Color(0xFF38BDF8)
    val UnlockGreen = Color(0xFF10B981)
    val UnlockGreenDark = Color(0xFF065F46)
    val WarningAmber = Color(0xFFF59E0B)
    val AlertRed = Color(0xFFEF4444)
    val AlertRedDark = Color(0xFF7F1D1D)
}

private val DarkColorScheme = darkColorScheme(
    primary = MonitorColors.AccentBlue,
    onPrimary = Color(0xFF04131E),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = MonitorColors.UnlockGreen,
    onSecondary = Color(0xFF032318),
    secondaryContainer = MonitorColors.UnlockGreenDark,
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = MonitorColors.WarningAmber,
    background = MonitorColors.PureBlack,
    onBackground = MonitorColors.TextPrimary,
    surface = MonitorColors.SurfaceDark,
    onSurface = MonitorColors.TextPrimary,
    surfaceVariant = MonitorColors.SurfaceElevated,
    onSurfaceVariant = MonitorColors.TextSecondary,
    outline = MonitorColors.BorderSubtle,
    error = MonitorColors.AlertRed,
    onError = Color.White
)

private val MonitorTypography = Typography(
    displayLarge = TextStyle(
        fontWeight = FontWeight.Light,
        fontSize = 76.sp,
        letterSpacing = (-2).sp,
        color = MonitorColors.TextPrimary
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        color = MonitorColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        color = MonitorColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        color = MonitorColors.TextSecondary
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        letterSpacing = 0.2.sp
    )
)

@Composable
fun SmartDoorMonitorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = MonitorTypography,
        content = content
    )
}
