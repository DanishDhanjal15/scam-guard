package com.scamguard.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.scamguard.core.Level

private val Light = lightColorScheme(
    primary = Color(0xFF0B5D4E), onPrimary = Color.White, primaryContainer = Color(0xFFCFE8E0), onPrimaryContainer = Color(0xFF06332B),
    secondary = Color(0xFF0B5D4E), secondaryContainer = Color(0xFFCFE8E0), onSecondaryContainer = Color(0xFF06332B),
    background = Color(0xFFF2F6F4), onBackground = Color(0xFF10231F), surface = Color(0xFFF2F6F4), onSurface = Color(0xFF10231F),
    surfaceVariant = Color(0xFFE2EAE7), onSurfaceVariant = Color(0xFF43544F), surfaceContainer = Color(0xFFE6EEEB),
    surfaceContainerHighest = Color.White, surfaceContainerLow = Color.White, outline = Color(0xFF71837D), outlineVariant = Color(0xFFCBD6D2), error = Color(0xFFB3261E),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF7FD0BC), onPrimary = Color(0xFF00382D), primaryContainer = Color(0xFF17473D), onPrimaryContainer = Color(0xFFCFE8E0),
    secondary = Color(0xFF7FD0BC), secondaryContainer = Color(0xFF17473D), onSecondaryContainer = Color(0xFFCFE8E0),
    background = Color(0xFF0D1613), onBackground = Color(0xFFE3ECE8), surface = Color(0xFF0D1613), onSurface = Color(0xFFE3ECE8),
    surfaceVariant = Color(0xFF24322E), onSurfaceVariant = Color(0xFFB4C4BE), surfaceContainer = Color(0xFF15211D),
    surfaceContainerHighest = Color(0xFF1B2925), surfaceContainerLow = Color(0xFF1B2925), outline = Color(0xFF83958F), outlineVariant = Color(0xFF33443F), error = Color(0xFFFFB4AB),
)

/** Text runs one step larger than Material's default: many readers will be older people. */
@Composable fun GuardTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) Dark else Light,
    typography = Typography().run {
        copy(
            headlineLarge = TextStyle(fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
            headlineSmall = TextStyle(fontSize = 25.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold),
            titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 27.sp),
            bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
            bodySmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            labelLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
            labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
        )
    }, content = content)

fun Level.color() = when (this) {
    Level.SAFE -> Color(0xFF0B5D4E); Level.WATCH -> Color(0xFF7A5200)
    Level.DANGER -> Color(0xFFA33A00); Level.EMERGENCY -> Color(0xFF9C1C16)
}
fun Level.title() = when (this) {
    Level.SAFE -> R.string.lv_safe; Level.WATCH -> R.string.lv_watch
    Level.DANGER -> R.string.lv_danger; Level.EMERGENCY -> R.string.lv_emergency
}
fun Level.advice() = when (this) {
    Level.SAFE -> R.string.lv_safe_d; Level.WATCH -> R.string.lv_watch_d
    Level.DANGER -> R.string.lv_danger_d; Level.EMERGENCY -> R.string.lv_emergency_d
}
