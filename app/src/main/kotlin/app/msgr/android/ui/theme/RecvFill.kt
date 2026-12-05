package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/*
 * The received-bubble fade (MSGR-27.14-ANDROID):
 *   .theme-root { --recv-fade: linear-gradient(135deg, var(--recv-1) 0%, var(--recv-2) 100%) }
 * owned here, once. It fills received text, attachment and voice-note bubbles only, with recvMuted for their meta
 * text; secondary controls and tappable cards keep NeutralFill.kt's neutral fade. It shares the accent fade's
 * geometry (AccentFill.kt's accentFillOffsets: recv1 exactly at the top-start corner, recv2 at the bottom-end,
 * mirrored in right-to-left layouts).
 */

/** The received-bubble fade's two stops: recv1 (top-start) then recv2 (bottom-end). */
fun recvFillStops(palette: MsgrPalette): List<Color> = listOf(palette.recv1, palette.recv2)

/** The received-bubble fade for [palette] in [layoutDirection]: the accent fade's brush over the recv stops. */
fun recvFillBrush(
    palette: MsgrPalette,
    layoutDirection: LayoutDirection,
): Brush = AccentFillBrush(recvFillStops(palette), layoutDirection)

/** The shared received-bubble brush for the active palette and layout direction, sized to whatever it fills. */
@Composable
@ReadOnlyComposable
fun recvFillBrush(): Brush = recvFillBrush(MsgrColors.current, LocalLayoutDirection.current)
