package app.msgr.android.ui.theme

import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The single source of visual values, copied from the msgr design canvas (Main artboard) so every screen is
 * built from named tokens and the set can later be swapped for design-system tokens in one place.
 */
object MsgrColors {
    val background = Color(0xFF0F1315)
    val surface = Color(0xFF171C1F)
    val surface2 = Color(0xFF1F262A)
    val border = Color(0xFF2A3338)
    val text = Color(0xFFEEF1EC)
    val muted = Color(0xFF9BA7A6)
    val accent = Color(0xFFC8F169)
    val onAccent = Color(0xFF111A00)
    val warn = Color(0xFFFFB199)
}

/** Layout measurements from the design canvas (390-wide artboard); dp values, named for where they apply. */
object MsgrDimens {
    /** Horizontal inset of screen headers and list rows. */
    val screenHorizontalPadding = 20.dp

    /** Height of a screen's title row. */
    val headerHeight = 48.dp

    /** Bottom tab bar height, including its 1dp top border. */
    val tabBarHeight = 80.dp

    /** Tab bar top border thickness. */
    val tabBarBorder = 1.dp

    /** Tab icon size (24-unit viewport drawn at 22dp). */
    val tabIconSize = 22.dp

    /** Vertical gap between the stacked elements of a form screen (registration). */
    val formSpacing = 16.dp

    /** One box of the six-box verification-code field. */
    val codeBoxWidth = 44.dp
    val codeBoxHeight = 52.dp

    /** Gap between code boxes, and their corner radius / border. */
    val codeBoxGap = 8.dp
    val codeBoxCorner = 10.dp
    val codeBoxBorder = 1.dp
}

/** Smallest touch target any interactive element may have (the canvas' 44pt floor). */
val MinTouchTarget = 44.dp

private val MsgrColorScheme =
    darkColorScheme(
        background = MsgrColors.background,
        surface = MsgrColors.surface,
        surfaceVariant = MsgrColors.surface2,
        outline = MsgrColors.border,
        onBackground = MsgrColors.text,
        onSurface = MsgrColors.text,
        onSurfaceVariant = MsgrColors.muted,
        primary = MsgrColors.accent,
        onPrimary = MsgrColors.onAccent,
        error = MsgrColors.warn,
    )

/** msgr's Material 3 theme: dark only (the canvas has no light palette), with the 44dp touch-target floor. */
@Composable
fun MsgrTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MsgrColorScheme,
        typography = MsgrMaterialTypography,
    ) {
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides MinTouchTarget,
            content = content,
        )
    }
}
