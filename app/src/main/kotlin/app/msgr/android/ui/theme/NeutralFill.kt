package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/*
 * The neutral fade (MSGR-27.18-ANDROID), the design system's (design/msgr/DesignSystem.dc.html)
 *   .theme-root { --neutral-fade: linear-gradient(135deg, var(--neutral-1) 0%, var(--neutral-2) 100%) }
 * owned here, once. It is drawn at rest on secondary controls (header icon buttons, unselected and outlined chips,
 * secondary and Cancel buttons), received message bubbles and tappable cards (the contact profile's call shortcuts,
 * the pinned-message bar, the chat list's message-request banner and the contact profile's failed-load Retry
 * card — the last two documented and pinned by MSGR-11.219-ANDROID). It shares the accent fade's geometry
 * (AccentFill.kt's accentFillOffsets: neutral1 exactly at the top-start corner, neutral2 at the bottom-end, mirrored
 * in right-to-left layouts). Disabled controls keep their flat colours; rows and the selected chip keep their own
 * fills.
 */

/** The neutral fade's two stops: neutral1 (top-start) then neutral2 (bottom-end). */
fun neutralFillStops(palette: MsgrPalette): List<Color> = listOf(palette.neutral1, palette.neutral2)

/** The neutral fade for [palette] laid out in [layoutDirection]: the accent fade's brush over the neutral stops. */
fun neutralFillBrush(
    palette: MsgrPalette,
    layoutDirection: LayoutDirection,
): Brush = AccentFillBrush(neutralFillStops(palette), layoutDirection)

/** The shared neutral-fill brush for the active palette and layout direction, sized to whatever it fills. */
@Composable
@ReadOnlyComposable
fun neutralFillBrush(): Brush = neutralFillBrush(MsgrColors.current, LocalLayoutDirection.current)
