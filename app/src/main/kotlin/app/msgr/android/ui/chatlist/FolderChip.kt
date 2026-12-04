package app.msgr.android.ui.chatlist

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill

// Chips are drawn 36dp tall but laid out at the 44dp touch floor; the row's padding gives back the difference so the
// visible spacing matches the canvas (14dp above, 10dp below).
private val chipTouchSlack: Dp = (MinTouchTarget - MsgrDimens.chipHeight) / 2
internal val ChipRowTopPadding: Dp = MsgrDimens.sectionTopPadding - chipTouchSlack
internal val ChipRowBottomPadding: Dp = MsgrDimens.chipRowBottomPadding - chipTouchSlack

/**
 * A user folder chip's menu hooks (MSGR-3.15-ANDROID): [onLongPress] opens the folder's menu, [open] says it is open,
 * and [onPlaced] receives the drawn 36dp pill's bounds in the root, so the menu can hang under a chip of the scrolled
 * row.
 */
internal class ChipMenuHooks(
    val open: Boolean,
    val onLongPress: () -> Unit,
    val onPlaced: (Rect) -> Unit,
)

/**
 * One folder chip: accent-filled when selected, outlined over the neutral fade otherwise (MSGR-27.18-ANDROID). A tap
 * selects it. A user folder's chip (MSGR-3.15-ANDROID) also takes [menu]: a long press opens its folder menu — with a
 * haptic tick, and without selecting the chip — the press scales it to 0.94, an open menu draws the artboard's 4dp
 * accent ring, and TalkBack gets the same menu as a "Folder options" custom action. Built-in chips (All, Unread) pass
 * null and offer none of it: a long press on them does nothing — no menu, no tick, no scale, and no selection on
 * release.
 */
@Composable
internal fun FolderChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String = "",
    menu: ChipMenuHooks? = null,
) {
    val shape = RoundedCornerShape(MsgrDimens.chipCorner)
    val tap by rememberUpdatedState(onClick)
    val hooks by rememberUpdatedState(menu)
    val haptics by rememberUpdatedState(LocalHapticFeedback.current)
    var pressed by remember { mutableStateOf(false) }
    val interactions = remember { MutableInteractionSource() }
    // MSGR-27.2-ANDROID: the selected fill is a press surface fed by the chip's own presses, drawn before the clip so
    // its 1dp growth shows outside the pill; an unselected chip keeps its outline over the raised press in its own
    // pill, fed by the same presses — no clip, which would cut the growth off. MSGR-27.18-ANDROID: the unselected pill
    // is the neutral fade at rest (the same press surface, grown with the chip's presses), its outline drawn over it.
    val look =
        if (selected) {
            Modifier.pressFill(accentFillBrush(), shape, interactions)
        } else {
            Modifier
                .pressFill(neutralFillBrush(), shape, interactions)
                .border(MsgrDimens.chipBorder, MsgrColors.border, shape)
        }
    val scale by animateFloatAsState(
        targetValue = if (pressed) MsgrDimens.CHIP_PRESSED_SCALE else 1f,
        animationSpec = tween(MsgrDimens.CHIP_PRESS_ANIMATION_MS),
        label = "chipPressScale",
    )
    val openMenu: () -> Unit = { hooks?.onLongPress?.invoke() }
    // Opening the menu by touch ticks once; TalkBack's "Folder options" action (below) gives its own feedback.
    val openByTouch: (() -> Unit)? =
        if (menu == null) {
            null
        } else {
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                openMenu()
            }
        }
    val optionsLabel = stringResource(R.string.chat_list_folder_options)
    val options: Pair<String, () -> Unit>? = if (menu == null) null else optionsLabel to openMenu
    val ring = MsgrColors.chipMenuRing
    Box(
        modifier =
        Modifier
            .minimumInteractiveComponentSize()
            .height(MsgrDimens.chipHeight)
            .onGloballyPositioned { coordinates -> hooks?.onPlaced?.invoke(coordinates.boundsInRoot()) }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }.drawBehind { if (hooks?.open == true) drawMenuRing(ring) }
            .then(look)
            .chipFocus(interactions, LocalIndication.current, onTap = { tap() })
            .chipGestures(interactions, onPressed = { pressed = it }, onTap = { tap() }, onLongPress = openByTouch)
            .chipSemantics(selected = selected, onTap = { tap() }, folderOptions = options)
            .then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag))
            .padding(horizontal = MsgrDimens.chipHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (selected) MsgrTypography.bodyStrong else MsgrTypography.body,
            color = if (selected) MsgrColors.onAccent else MsgrColors.text,
        )
    }
}

/**
 * A tap selects; a long press never selects — detectTapGestures never reports a tap after a long press it handled. So
 * the long-press branch is always installed: a chip with a menu ([onLongPress] non-null) opens it, and a built-in chip
 * (null) swallows the hold, so lifting after it selects nothing. Without that branch a held built-in chip would be
 * selected on release. Only a chip with a menu reacts to the press itself ([onPressed], the 0.94 scale); every chip
 * reports its presses to [interactions], so the shared press indication (MSGR-27.2-ANDROID) shows on All and Unread
 * too.
 */
private fun Modifier.chipGestures(
    interactions: MutableInteractionSource,
    onPressed: (Boolean) -> Unit,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?,
): Modifier {
    val hasMenu = onLongPress != null
    return pointerInput(hasMenu, interactions) {
        detectTapGestures(
            onPress = { offset ->
                onPressed(hasMenu)
                val press = PressInteraction.Press(offset)
                interactions.emit(press)
                val released = tryAwaitRelease()
                interactions.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                onPressed(false)
            },
            onLongPress = { _: Offset -> onLongPress?.invoke() },
            onTap = { onTap() },
        )
    }
}

/**
 * What 3.5's selectable() gave every chip and the gesture layer alone does not: the theme's press indication over
 * [interactions] (which [chipGestures] feeds), keyboard / D-pad focus, and activation of a focused chip by Enter,
 * numpad Enter, the D-pad centre key or Space on release, as clickable() does. Keys never open a folder's menu (that
 * stays the long press and the "Folder options" action). The key handler sits before focusable() so it sees the
 * focused chip's key events.
 */
private fun Modifier.chipFocus(
    interactions: MutableInteractionSource,
    press: Indication,
    onTap: () -> Unit,
): Modifier = indication(interactions, press)
    .onKeyEvent { event ->
        val activates = event.key in ChipActivationKeys
        if (activates && event.type == KeyEventType.KeyUp) onTap()
        activates
    }.focusable(interactionSource = interactions)

private val ChipActivationKeys = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)

/**
 * The gesture layer replaced 3.5's selectable(), so the Tab role, the selected state and the click action are set
 * here; [folderOptions] (label to action) is a user folder's "Folder options" custom action.
 */
private fun Modifier.chipSemantics(
    selected: Boolean,
    onTap: () -> Unit,
    folderOptions: Pair<String, () -> Unit>?,
): Modifier = semantics(mergeDescendants = true) {
    role = Role.Tab
    this.selected = selected
    onClick {
        onTap()
        true
    }
    folderOptions?.let { (label, open) ->
        customActions =
            listOf(
                CustomAccessibilityAction(label) {
                    open()
                    true
                },
            )
    }
}

/** The artboard's `box-shadow: 0 0 0 4px` ring: a 4dp stroke just outside the pill, drawn before the clip. */
private fun DrawScope.drawMenuRing(color: Color) {
    val spread = MsgrDimens.chipMenuRing.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(-spread / 2, -spread / 2),
        size = Size(size.width + spread, size.height + spread),
        cornerRadius = CornerRadius(MsgrDimens.chipCorner.toPx() + spread / 2),
        style = Stroke(width = spread),
    )
}

/**
 * The dashed round "Edit folders" button at the end of the chip row (MSGR-3.14-ANDROID: it replaced 3.5's "New
 * folder" plus and opens the Chat folders screen). The 36dp dashed circle is drawn inside a 44dp clickable node, so
 * the node a test or TalkBack finds measures the touch floor itself, not just its touch slop.
 */
@Composable
internal fun EditFoldersButton(onClick: () -> Unit) {
    Box(
        modifier =
        Modifier
            .size(MinTouchTarget)
            .clip(RoundedCornerShape(MsgrDimens.chipCorner))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val border = MsgrColors.border
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.chipHeight)
                .drawBehind {
                    val width = MsgrDimens.chipBorder.toPx()
                    val dash = MsgrDimens.newFolderDash.toPx()
                    drawRoundRect(
                        color = border,
                        cornerRadius = CornerRadius(MsgrDimens.chipCorner.toPx()),
                        style = Stroke(width = width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ChatListIcons.editFolders,
                contentDescription = stringResource(R.string.chat_list_edit_folders),
                tint = MsgrColors.muted,
            )
        }
    }
}
