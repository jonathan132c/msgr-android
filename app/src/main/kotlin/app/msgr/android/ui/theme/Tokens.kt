package app.msgr.android.ui.theme

import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

// Split for the 800-line cap (same package): MsgrDimens lives in MsgrDimens.kt, MsgrColors and MsgrSwitchColors in
// Colors.kt.

/** Smallest touch target any interactive element may have (the canvas' 44pt floor). */
val MinTouchTarget = 44.dp

/** Opacity of a disabled control's content (Material's 38%), so it reads as disabled (MSGR-11.15-ANDROID). */
const val DISABLED_CONTENT_ALPHA = 0.38f

/** A person already in the group, on Add members' list (MSGR-6.4-ANDROID, the artboard's opacity 0.55). */
const val ALREADY_MEMBER_ALPHA = 0.55f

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
