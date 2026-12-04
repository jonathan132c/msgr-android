package app.msgr.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/*
 * The accent fade (MSGR-27.11-ANDROID), the design system's (design/msgr/DesignSystem.dc.html)
 *   .theme-root { --accent-fade: linear-gradient(135deg, var(--accent-1) 0%, var(--accent-2) 100%) }
 * owned here, once, so every filled accent surface (primary buttons, unread badges, sent bubbles, switches on,
 * checked boxes, selected radio dots, the selected folder chip) draws the same brush. Thin progress bars and
 * timers (4dp or less) and every text, icon, link, ring, active-tab and focus-outline use stay the flat accent.
 */

/** The fade's two stops: accent1 then accent2, each lerped from [MsgrPalette.surface] by [progress] (0 = surface). */
fun accentFillStops(
    palette: MsgrPalette,
    progress: Float = 1f,
): List<Color> {
    val from = lerp(palette.surface, palette.accent1, progress)
    return listOf(from, lerp(palette.surface, palette.accent2, progress))
}

/**
 * The 135deg gradient line for a box of [size], as CSS draws it: the line runs through the centre at 135deg and is
 * long enough that the top-start corner is exactly 0 % (accent1) and the bottom-end corner exactly 100 % (accent2).
 * In a right-to-left layout the line is mirrored, so accent1 still sits at the top-START (the right) corner.
 */
fun accentFillOffsets(
    size: Size,
    layoutDirection: LayoutDirection,
): Pair<Offset, Offset> {
    // Half the CSS gradient length (|w·sin a| + |h·cos a|) / 2 at a = 135deg, projected onto each axis (·cos 45deg):
    // (w + h)·cos 45deg / 2 · cos 45deg = (w + h) / 4.
    val reach = (size.width + size.height) / FADE_REACH_DIVISOR
    val cx = size.width / 2f
    val cy = size.height / 2f
    return if (layoutDirection == LayoutDirection.Ltr) {
        Offset(cx - reach, cy - reach) to Offset(cx + reach, cy + reach)
    } else {
        Offset(cx + reach, cy - reach) to Offset(cx - reach, cy + reach)
    }
}

private const val FADE_REACH_DIVISOR = 4f

/** The fade as a size-aware brush, so `Modifier.background(brush, shape)` fits it to whatever it fills. */
@Immutable
class AccentFillBrush(
    private val stops: List<Color>,
    private val layoutDirection: LayoutDirection,
) : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val (start, end) = accentFillOffsets(size, layoutDirection)
        return LinearGradientShader(from = start, to = end, colors = stops)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is AccentFillBrush) return false
        return other.stops == stops && other.layoutDirection == layoutDirection
    }

    override fun hashCode(): Int = 31 * stops.hashCode() + layoutDirection.hashCode()
}

/**
 * The shared accent-fill brush for the active palette and layout direction. [progress] below 1 fades each stop from
 * the surface (MSGR-21.1's sent bubble entering from the composer field's look).
 */
@Composable
@ReadOnlyComposable
fun accentFillBrush(progress: Float = 1f): Brush {
    val stops = accentFillStops(MsgrColors.current, progress)
    return AccentFillBrush(stops, LocalLayoutDirection.current)
}

/** [accentFillBrush] when [filled], else a flat [otherwise] (an unselected chip, an off switch, an incoming bubble). */
@Composable
@ReadOnlyComposable
fun accentFillOr(
    filled: Boolean,
    otherwise: Color,
): Brush = if (filled) accentFillBrush() else SolidColor(otherwise)

/**
 * A Material button's colours over the fade: its container is transparent so the fade drawn by
 * [Modifier.accentFill] beneath it shows, the label is onAccent; disabled keeps the caller's flat colours. The
 * button's own size, padding and touch target are untouched.
 */
@Composable
fun accentButtonColors(
    disabledContainerColor: Color = ButtonDefaults.buttonColors().disabledContainerColor,
    disabledContentColor: Color = ButtonDefaults.buttonColors().disabledContentColor,
): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = Color.Transparent,
    contentColor = MsgrColors.onAccent,
    disabledContainerColor = disabledContainerColor,
    disabledContentColor = disabledContentColor,
)

/**
 * Draws [brush] in [shape] behind the content while [enabled]; a disabled control keeps its flat container. The fill is
 * a press surface (MSGR-27.2-ANDROID, [pressFill]): held, it grows 1dp per side with its corners +1dp.
 */
fun Modifier.accentFill(
    brush: Brush,
    shape: Shape = RectangleShape,
    enabled: Boolean = true,
): Modifier = if (enabled) pressFill(brush, shape) else this

/**
 * The privacy switch's drawing (MSGR-3.8-ANDROID, Privacy artboard), shared by every on/off switch so an on track is
 * the fade: a [MsgrDimens.switchTrackWidth] track and its knob, centred in the switch's touch box. Decorative only —
 * the caller's row carries the toggleable semantics and the touch target. Given the row's [interactions], an on track
 * grows with the row's press (MSGR-27.2-ANDROID); an off track keeps its flat colour.
 */
@Composable
fun MsgrSwitchVisual(
    checked: Boolean,
    modifier: Modifier = Modifier,
    interactions: InteractionSource? = null,
) {
    val track = accentFillOr(checked, MsgrSwitchColors.trackOff)
    Box(
        modifier = modifier.size(MsgrDimens.switchTouchWidth, MsgrDimens.switchTouchHeight),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.switchTrackWidth, MsgrDimens.switchTrackHeight)
                .then(
                    if (checked && interactions != null) {
                        Modifier.pressFill(track, CircleShape, interactions)
                    } else {
                        Modifier.background(track, CircleShape)
                    },
                )
                .padding(MsgrDimens.switchTrackPadding),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier =
                Modifier
                    .size(MsgrDimens.switchKnobSize)
                    .background(if (checked) MsgrSwitchColors.knobOn else MsgrSwitchColors.knobOff, CircleShape),
            )
        }
    }
}
