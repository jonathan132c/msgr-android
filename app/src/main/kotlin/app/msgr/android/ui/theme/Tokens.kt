package app.msgr.android.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

// Split for the 800-line cap (same package): MsgrDimens lives in MsgrDimens.kt, the palettes, MsgrColors and
// MsgrSwitchColors in Colors.kt / ColorsLight.kt, the appearance resolution in Appearance.kt.

/** Smallest touch target any interactive element may have (the canvas' 44pt floor). */
val MinTouchTarget = 44.dp

/** Opacity of a disabled control's content (Material's 38%), so it reads as disabled (MSGR-11.15-ANDROID). */
const val DISABLED_CONTENT_ALPHA = 0.38f

/** A person already in the group, on Add members' list (MSGR-6.4-ANDROID, the artboard's opacity 0.55). */
const val ALREADY_MEMBER_ALPHA = 0.55f

/**
 * Material's color scheme for a palette: the same eleven mapped slots in both variants (onError = onWarn since
 * MSGR-27.9-ANDROID).
 */
fun materialColorScheme(palette: MsgrPalette): ColorScheme = if (palette.isDark) {
    darkColorScheme(
        background = palette.background,
        surface = palette.surface,
        surfaceVariant = palette.surface2,
        outline = palette.border,
        onBackground = palette.text,
        onSurface = palette.text,
        onSurfaceVariant = palette.muted,
        primary = palette.accent,
        onPrimary = palette.onAccent,
        error = palette.warn,
        onError = palette.onWarn,
    )
} else {
    lightColorScheme(
        background = palette.background,
        surface = palette.surface,
        surfaceVariant = palette.surface2,
        outline = palette.border,
        onBackground = palette.text,
        onSurface = palette.text,
        onSurfaceVariant = palette.muted,
        primary = palette.accent,
        onPrimary = palette.onAccent,
        error = palette.warn,
        onError = palette.onWarn,
    )
}

private val DarkColorScheme = materialColorScheme(DarkPalette)
private val LightColorScheme = materialColorScheme(LightPalette)

/**
 * msgr's Material 3 theme with the 44dp touch-target floor. Light or dark follows [dark], which defaults to the
 * resolved appearance (the device setting while no choice is saved, MSGR-25.3-ANDROID); the matching palette is
 * provided as [LocalMsgrColors].
 */
// ExperimentalMaterial3Api: LocalRippleConfiguration (material3 1.3) is the only switch for Material's own ripples.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MsgrTheme(
    dark: Boolean = rememberResolvedDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (dark) DarkColorScheme else LightColorScheme,
        typography = MsgrMaterialTypography,
    ) {
        // MSGR-27.2-ANDROID: no default ripple anywhere. Foundation clickables take the shared press indication;
        // Material components build ripple() themselves, which a null configuration turns off.
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides MinTouchTarget,
            LocalMsgrColors provides paletteFor(dark),
            LocalIndication provides MsgrPressIndication,
            LocalRippleConfiguration provides null,
            content = content,
        )
    }
}
