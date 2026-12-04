package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection

/*
 * The warn fade (MSGR-27.9-ANDROID), the design system's (design/msgr/Main.dc.html)
 *   .theme-root { --warn-fade: linear-gradient(135deg, var(--warn-1) 0%, var(--warn-2) 100%) }
 * owned here, once, so every surface filled with warn (the call screen's Leave and Decline pills, the Delete folder
 * confirmation, the backups acknowledgement's checked box) draws the same brush. It is AccentFill.kt's brush with the
 * warn stops: the same 135deg geometry, top-start exactly warn1 and bottom-end exactly warn2, mirrored in RTL. Text and
 * icons on it are onWarn (white); destructive text and icons on normal backgrounds stay the flat warn.
 */

/** The fade's two stops: warn1 then warn2 (the same values in both themes). */
fun warnFillStops(palette: MsgrPalette): List<Color> = listOf(palette.warn1, palette.warn2)

/** The shared warn-fill brush for the active palette and layout direction. */
@Composable
@ReadOnlyComposable
fun warnFillBrush(): Brush = AccentFillBrush(warnFillStops(MsgrColors.current), LocalLayoutDirection.current)
