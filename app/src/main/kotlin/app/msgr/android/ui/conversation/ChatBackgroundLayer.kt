package app.msgr.android.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.pressRaised

/**
 * The message list's area (MSGR-29.1-ANDROID): the chat background photo ([image]; none = the screen's default
 * background shows through), cropped to fill the area and drawn under [content], and the [backgroundLongPress] that
 * calls [onLongPress] for a press no bubble in [content] claimed. The photo is decorative — TalkBack reads the
 * messages. Bubbles, their timestamps, the header and the composer keep their own opaque surfaces, so they read the
 * same over any photo.
 */
@Composable
internal fun ChatBackgroundArea(
    image: ImageBitmap?,
    onLongPress: () -> Unit,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val presses = remember { BubblePresses() }
    val longPress by rememberUpdatedState(onLongPress)
    Box(
        modifier =
        modifier
            .backgroundLongPress(presses) { longPress() }
            .testTag(ConversationTags.BACKGROUND_AREA),
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().testTag(ConversationTags.CHAT_BACKGROUND),
            )
        }
        CompositionLocalProvider(LocalBubblePresses provides presses) { content() }
    }
}

/**
 * The header's three-dot overflow button and its menu (MSGR-29.1-ANDROID): "Change chat background" opens the photo
 * picker, and while a background is set ([hasBackground]) "Remove chat background" restores the default — the same
 * choices as [ChatBackgroundSheet].
 */
@Composable
internal fun ChatOverflowMenu(
    hasBackground: Boolean,
    actions: ConversationActions,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier = Modifier.testTag(ConversationTags.OVERFLOW_BUTTON)) {
        HeaderButton(ConversationIcons.more, stringResource(R.string.conversation_more_options), true) { open = true }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.testTag(ConversationTags.OVERFLOW_MENU),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.conversation_change_background), style = MsgrTypography.body) },
                onClick = {
                    open = false
                    actions.onChangeChatBackground()
                },
                // MSGR-27.2-ANDROID: Material's ripple is off, so each menu item takes the raised press.
                modifier = Modifier.pressRaised(RectangleShape),
            )
            if (hasBackground) {
                DropdownMenuItem(
                    text = {
                        Text(stringResource(R.string.conversation_remove_background), style = MsgrTypography.body)
                    },
                    onClick = {
                        open = false
                        actions.onRemoveChatBackground()
                    },
                    modifier = Modifier.pressRaised(RectangleShape),
                )
            }
        }
    }
}

/**
 * The change-chat-background sheet a background long-press opens (MSGR-29.1-ANDROID), in MessageMenu's form: a scrim
 * that closes it and a bottom sheet with "Change chat background" and, while one is set ([hasBackground]), "Remove
 * chat background". An overlay in the conversation's window, so it holds Back itself.
 */
@Composable
internal fun ChatBackgroundSheet(
    hasBackground: Boolean,
    actions: ConversationActions,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .background(MsgrColors.scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = stringResource(R.string.conversation_close_menu),
                    onClick = onDismiss,
                ),
        )
        val title = stringResource(R.string.conversation_background_options)
        Column(
            modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(SHEET_SHAPE)
                .background(MsgrColors.surface)
                .padding(vertical = MsgrDimens.messageMenuPadding)
                .semantics { paneTitle = title }
                .testTag(ConversationTags.BACKGROUND_OPTIONS),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.messageMenuGap),
        ) {
            SheetRow(R.string.conversation_change_background) {
                onDismiss()
                actions.onChangeChatBackground()
            }
            if (hasBackground) {
                SheetRow(R.string.conversation_remove_background) {
                    onDismiss()
                    actions.onRemoveChatBackground()
                }
            }
        }
    }
}

@Composable
private fun SheetRow(
    @StringRes label: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .padding(horizontal = MsgrDimens.messageMenuPadding)
            .fillMaxWidth()
            .height(MinTouchTarget)
            .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = MsgrDimens.composerFieldPadding),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text = stringResource(label), style = MsgrTypography.body, color = MsgrColors.text)
    }
}

/** The sheet's rounded top, MessageMenu's. */
private val SHEET_SHAPE =
    RoundedCornerShape(topStart = MsgrDimens.messageMenuCorner, topEnd = MsgrDimens.messageMenuCorner)
