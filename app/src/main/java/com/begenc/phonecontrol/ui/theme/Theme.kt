package com.begenc.phonecontrol.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.begenc.phonecontrol.data.ThemeMode

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF8E9BFF),
    onPrimary = Color(0xFF0B0F1C),
    primaryContainer = Color(0xFF262E5C),
    onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Color(0xFF3DDCC4),
    onSecondary = Color(0xFF00201B),
    secondaryContainer = Color(0xFF0E3B36),
    onSecondaryContainer = Color(0xFFB4F4E8),
    tertiary = Color(0xFFFFB95C),
    onTertiary = Color(0xFF2A1700),
    tertiaryContainer = Color(0xFF4A3110),
    onTertiaryContainer = Color(0xFFFFDDB4),
    error = Color(0xFFFF7A7A),
    errorContainer = Color(0xFF4D1A1D),
    onErrorContainer = Color(0xFFFFDAD8),
    background = Color(0xFF090C14),
    onBackground = Color(0xFFE7EAF3),
    surface = Color(0xFF090C14),
    onSurface = Color(0xFFE7EAF3),
    surfaceVariant = Color(0xFF1A2032),
    onSurfaceVariant = Color(0xFF9CA5BB),
    surfaceContainerLowest = Color(0xFF06080E),
    surfaceContainerLow = Color(0xFF0F1320),
    surfaceContainer = Color(0xFF131826),
    surfaceContainerHigh = Color(0xFF1A2031),
    surfaceContainerHighest = Color(0xFF222A3E),
    outline = Color(0xFF3A4359),
    outlineVariant = Color(0xFF242B3D),
    inverseSurface = Color(0xFFE7EAF3),
    inverseOnSurface = Color(0xFF121726),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF4652D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E5FF),
    onPrimaryContainer = Color(0xFF111A6B),
    secondary = Color(0xFF00897A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDF5EE),
    onSecondaryContainer = Color(0xFF00352E),
    tertiary = Color(0xFFB86A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE6C7),
    onTertiaryContainer = Color(0xFF3D2200),
    error = Color(0xFFC9363C),
    errorContainer = Color(0xFFFFE2E0),
    onErrorContainer = Color(0xFF5E0C10),
    background = Color(0xFFF4F6FB),
    onBackground = Color(0xFF111626),
    surface = Color(0xFFF4F6FB),
    onSurface = Color(0xFF111626),
    surfaceVariant = Color(0xFFE6E9F2),
    onSurfaceVariant = Color(0xFF586178),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFAFBFE),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEDF0F7),
    surfaceContainerHighest = Color(0xFFE4E8F1),
    outline = Color(0xFFC5CBD9),
    outlineVariant = Color(0xFFE1E5EE),
    inverseSurface = Color(0xFF1B2133),
    inverseOnSurface = Color(0xFFF0F2F8),
)

@Immutable
data class Extra(val success: Color, val successContainer: Color, val heroStart: Color, val heroEnd: Color, val isDark: Boolean)

val LocalExtra = staticCompositionLocalOf { Extra(Color.Green, Color.Green, Color.Blue, Color.Cyan, true) }

private val AppTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
        bodyMedium = bodyMedium.copy(lineHeight = 21.sp),
    )
}

val Overline = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    val scheme: ColorScheme = if (dark) DarkScheme else LightScheme
    val extra = if (dark) Extra(Color(0xFF4BD98A), Color(0xFF123824), Color(0xFF2A3478), Color(0xFF0F4E5A), true)
    else Extra(Color(0xFF168A4C), Color(0xFFD5F5E1), Color(0xFF4652D6), Color(0xFF00897A), false)
    androidx.compose.runtime.CompositionLocalProvider(LocalExtra provides extra) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}

/** Material Symbols Rounded yollarından vektör simgeler. */
object Ic {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 960f, 960f).apply {
        group(translationY = 960f) { addPath(addPathNodes(path), fill = SolidColor(Color.Black)) }
    }.build()

    val Eye by lazy { icon("eye", IconPaths.visibility) }
    val EyeFill by lazy { icon("eyeF", IconPaths.visibilityFill) }
    val Hand by lazy { icon("hand", IconPaths.backHand) }
    val HandFill by lazy { icon("handF", IconPaths.backHandFill) }
    val Power by lazy { icon("power", IconPaths.powerSettingsNew) }
    val Settings by lazy { icon("settings", IconPaths.settings) }
    val Face by lazy { icon("face", IconPaths.face) }
    val Camera by lazy { icon("camera", IconPaths.photoCamera) }
    val Accessibility by lazy { icon("a11y", IconPaths.accessibilityNew) }
    val Check by lazy { icon("check", IconPaths.checkCircleFill) }
    val CheckOutline by lazy { icon("checkO", IconPaths.checkCircle) }
    val Warning by lazy { icon("warn", IconPaths.warningFill) }
    val Tune by lazy { icon("tune", IconPaths.tune) }
    val Click by lazy { icon("click", IconPaths.adsClick) }
    val Pinch by lazy { icon("pinch", IconPaths.pinch) }
    val Volume by lazy { icon("vol", IconPaths.volumeUp) }
    val Back by lazy { icon("back", IconPaths.arrowBack) }
    val Close by lazy { icon("close", IconPaths.close) }
    val Refresh by lazy { icon("refresh", IconPaths.refresh) }
    val Pause by lazy { icon("pause", IconPaths.pause) }
    val Play by lazy { icon("play", IconPaths.playArrow) }
    val Dark by lazy { icon("dark", IconPaths.darkMode) }
    val Light by lazy { icon("light", IconPaths.lightMode) }
    val Auto by lazy { icon("auto", IconPaths.brightnessAuto) }
    val Language by lazy { icon("lang", IconPaths.language) }
    val Lock by lazy { icon("lock", IconPaths.lock) }
    val Vibration by lazy { icon("vib", IconPaths.vibration) }
    val Touch by lazy { icon("touch", IconPaths.touchApp) }
    val Swipe by lazy { icon("swipe", IconPaths.swipe) }
    val SwipeVertical by lazy { icon("swipeV", IconPaths.swipeVertical) }
    val QuickFix by lazy { icon("fix", IconPaths.autoFixHigh) }
    val Target by lazy { icon("target", IconPaths.centerFocusStrong) }
    val Pointer by lazy { icon("pointer", IconPaths.panToolAlt) }
    val Info by lazy { icon("info", IconPaths.info) }
    val Smile by lazy { icon("smile", IconPaths.sentimentSatisfied) }
    val FrontHand by lazy { icon("fhand", IconPaths.frontHand) }
    val Done by lazy { icon("done", IconPaths.done) }
}
