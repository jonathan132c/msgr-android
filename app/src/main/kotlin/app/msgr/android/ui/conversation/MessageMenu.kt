package app.msgr.android.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPressIndication
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.StoredReaction

/**
 * The long-press menu over the conversation (MSGR-5.6-ANDROID): a scrim that closes it, and a bottom sheet with the
 * reaction bar (six quick emoji and "More reactions", which opens the full picker), then Reply (texts only), Edit
 * (this account's own text inside 24 h), Pin / Unpin and Copy (texts only). Every target is at least 44dp. It is an
 * overlay in the conversation's window, so it holds Back itself: Back closes the menu, never the conversation.
 * Since MSGR-5.23-ANDROID every emoji (bar and picker) renders at [MsgrTypography.reactionEmoji], 1.5x the old 15sp.
 * Since MSGR-27.5-ANDROID every row and reaction button presses with the shared 1dp growth, unclipped ([menuPress]).
 */
@Composable
internal fun MessageMenu(
    menu: MessageMenuState,
    actions: ConversationActions,
) {
    val message = menu.message
    val isText = message.kind == MessageKind.Text
    BackHandler(onBack = actions::onDismissMenu)
    Box(modifier = Modifier.fillMaxSize()) {
        val close = stringResource(R.string.conversation_close_menu)
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .background(MsgrColors.scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = close,
                    onClick = actions::onDismissMenu,
                ),
        )
        Column(
            modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(SHEET_SHAPE)
                .background(MsgrColors.surface)
                // Sides per row (MSGR-5.23-ANDROID): the reaction bar's inset narrows below 340dp (MSGR-11.192).
                .padding(vertical = MsgrDimens.messageMenuPadding)
                .testTag(ConversationTags.MESSAGE_MENU),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.messageMenuGap),
        ) {
            ReactionBar(menu, actions)
            if (menu.pickerOpen) EmojiPicker(menu, actions)
            if (isText) MenuRow(R.string.conversation_reply) { actions.onReply(message) }
            if (menu.canEdit) MenuRow(R.string.conversation_edit) { actions.onEdit(message) }
            if (menu.pinned) {
                MenuRow(R.string.conversation_unpin) { actions.onPin(message, unpin = true) }
            } else {
                MenuRow(R.string.conversation_pin) { actions.onPin(message, unpin = false) }
            }
            if (isText) MenuRow(R.string.conversation_copy) { actions.onCopy(message) }
        }
    }
}

@Composable
private fun ReactionBar(
    menu: MessageMenuState,
    actions: ConversationActions,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // MSGR-11.192-ANDROID: the menu rows' 16dp wherever the bar fits inside it, 4dp only on narrower sheets.
        val inset = if (maxWidth >= WIDE_BAR_MIN_WIDTH) MsgrDimens.messageMenuPadding else MsgrDimens.reactionBarPadding
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = inset),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Reactions.QUICK.forEach { EmojiButton(it, menu, actions) }
            val more = stringResource(R.string.conversation_more_emoji)
            val interactions = remember { MutableInteractionSource() }
            Box(
                modifier =
                Modifier
                    .size(MinTouchTarget)
                    .menuPress(interactions, fill = null, onClick = actions::onOpenEmojiPicker)
                    .semantics { contentDescription = more },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "+", style = MsgrTypography.bodyStrong, color = MsgrColors.text)
            }
        }
    }
}

@Composable
private fun EmojiPicker(
    menu: MessageMenuState,
    actions: ConversationActions,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(MinTouchTarget),
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.messageMenuPadding)
            .heightIn(max = PICKER_MAX_HEIGHT)
            .testTag(ConversationTags.EMOJI_PICKER),
    ) {
        items(Reactions.ALL) { EmojiButton(it, menu, actions) }
    }
}

/** One emoji: picking this account's current reaction again removes it. */
@Composable
private fun EmojiButton(
    emoji: String,
    menu: MessageMenuState,
    actions: ConversationActions,
) {
    val selected = emoji == menu.ownReaction
    val description =
        if (selected) {
            stringResource(R.string.conversation_remove_reaction)
        } else {
            stringResource(R.string.conversation_react_with, emoji)
        }
    val interactions = remember { MutableInteractionSource() }
    // The unselected button's fill was the sheet's own surface, so it presses as the raised fill instead.
    val fill = if (selected) MsgrColors.surface2 else null
    Box(
        modifier =
        Modifier
            .size(MinTouchTarget)
            .menuPress(interactions, fill) { actions.onReact(menu.message, if (selected) null else emoji) }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = emoji, style = MsgrTypography.reactionEmoji)
    }
}

@Composable
private fun MenuRow(
    @StringRes label: Int,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier =
        Modifier
            .padding(horizontal = MsgrDimens.messageMenuPadding)
            .fillMaxWidth()
            .height(MinTouchTarget)
            .menuPress(interactions, fill = null, onClick = onClick)
            .padding(horizontal = MsgrDimens.composerFieldPadding),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text = stringResource(label), style = MsgrTypography.body, color = MsgrColors.text)
    }
}

/**
 * A menu control's press and click (MSGR-27.5-ANDROID): the shared press in the control's rounded shape — the raised
 * fill for an unfilled control, or [fill] grown while held — fed by the clickable's own [interactions], so the surface
 * owns the press and the theme indication defers to it. No clip sits before it: a clip cut the 1dp growth off.
 */
private fun Modifier.menuPress(
    interactions: MutableInteractionSource,
    fill: Color?,
    onClick: () -> Unit,
): Modifier {
    val press =
        if (fill == null) {
            pressRaised(MENU_CONTROL_SHAPE, interactions = interactions, hover = true)
        } else {
            pressFill(SolidColor(fill), MENU_CONTROL_SHAPE, interactions)
        }
    return press.clickable(
        interactionSource = interactions,
        indication = MsgrPressIndication,
        role = Role.Button,
        onClick = onClick,
    )
}

/** The menu rows' and reaction buttons' rounded shape. */
private val MENU_CONTROL_SHAPE = RoundedCornerShape(MsgrDimens.composerControlCorner)

/**
 * The reactions under a bubble (MSGR-5.6-ANDROID): one chip per emoji with how many people chose it, in first-seen
 * order; nothing at all when there are none.
 */
@Composable
internal fun ReactionChips(
    messageId: String,
    reactions: List<StoredReaction>,
    outgoing: Boolean,
) {
    if (reactions.isEmpty()) return
    val counts = reactions.groupingBy { it.emoji }.eachCount()
    Row(
        modifier = Modifier.padding(top = MsgrDimens.reactionChipTop).testTag(ConversationTags.reactions(messageId)),
        horizontalArrangement =
        Arrangement.spacedBy(MsgrDimens.reactionChipGap, if (outgoing) Alignment.End else Alignment.Start),
    ) {
        counts.forEach { (emoji, count) ->
            Box(
                modifier =
                Modifier
                    .height(MsgrDimens.reactionChipHeight)
                    .clip(RoundedCornerShape(MsgrDimens.reactionChipCorner))
                    .background(MsgrColors.surface2)
                    .padding(horizontal = MsgrDimens.reactionChipPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (count > 1) stringResource(R.string.conversation_reaction_count, emoji, count) else emoji,
                    style = MsgrTypography.caption,
                    color = MsgrColors.text,
                )
            }
        }
    }
}

/** The sheet's rounded top. */
private val SHEET_SHAPE =
    RoundedCornerShape(topStart = MsgrDimens.messageMenuCorner, topEnd = MsgrDimens.messageMenuCorner)

/**
 * The narrowest sheet whose reaction bar takes the menu rows' 16dp inset (MSGR-11.192-ANDROID): six quick emoji and
 * "More reactions", seven 44dp targets, inside 16dp each side = 340dp. Narrower sheets (CI's 320dp phone) keep
 * [MsgrDimens.reactionBarPadding] so every target stays 44dp.
 */
private val WIDE_BAR_MIN_WIDTH = MinTouchTarget * 7 + MsgrDimens.messageMenuPadding * 2

/** The picker grid's tallest: five rows of 44dp targets, scrolling past that. */
private val PICKER_MAX_HEIGHT = MinTouchTarget * 5
