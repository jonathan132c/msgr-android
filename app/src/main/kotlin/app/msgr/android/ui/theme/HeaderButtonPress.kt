package app.msgr.android.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

/**
 * An unfilled 44dp header-style icon button's press and click (MSGR-11.214-ANDROID, the MSGR-27.2 review nit): the
 * raised fill in the chat list's header-button shape — a [MsgrDimens.headerButtonCorner] rounded square, +1dp while
 * held — instead of the circle the theme's indication draws for a square control, so every header button presses
 * alike. [interactions] (remembered by the caller) feeds both the [pressRaised] surface and the clickable, so the
 * surface owns the press, its press keys, the focus ring and the mouse-hover fill (in the same rounded square), and the
 * indication defers to it (no second press). No clip may sit before it: it would cut off the 1dp growth.
 *
 * `hover = true` adds no behaviour: these buttons already drew the indication's mouse-hover fill before this nit, and
 * an owning surface makes MsgrPressIndication skip that fill (`onSurface`), so without it the nit would drop hover.
 */
fun Modifier.headerButtonPress(
    interactions: MutableInteractionSource,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = pressRaised(RoundedCornerShape(MsgrDimens.headerButtonCorner), enabled, interactions, hover = true)
    .clickable(
        interactionSource = interactions,
        indication = MsgrPressIndication,
        enabled = enabled,
        role = Role.Button,
        onClick = onClick,
    )
