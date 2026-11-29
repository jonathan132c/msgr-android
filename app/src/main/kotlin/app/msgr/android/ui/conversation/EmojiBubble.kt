package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.emojiMetaCorner
import app.msgr.android.ui.theme.emojiMetaHorizontal
import app.msgr.android.ui.theme.emojiMetaVertical
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.conversation.EmojiMessages
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus

/**
 * Whether [message] renders as [EmojiBubble] (MSGR-5.21-ANDROID): a text of one or two emoji only
 * ([EmojiMessages.isLarge]). A message quoting another message or a story, or carrying a link preview, keeps the
 * regular bubble, which those blocks need.
 */
internal fun showsLargeEmoji(message: MessageRow): Boolean = message.kind == MessageKind.Text &&
    message.quote == null &&
    message.storyQuote == null &&
    message.linkPreview == null &&
    EmojiMessages.isLarge(message.body)

/**
 * The text [EmojiBubble] draws for [body] (MSGR-11.197-ANDROID): [EmojiMessages] skips whitespace when it counts, so
 * leading and trailing whitespace is dropped and any run between the emoji (a newline included) becomes one space —
 * never a blank 30sp line. Render-only: classification still reads the stored body unchanged.
 */
internal fun largeEmojiText(body: String?): String = buildString {
    var spacePending = false
    for (character in body.orEmpty()) {
        if (character.isWhitespace()) {
            spacePending = isNotEmpty()
        } else {
            if (spacePending) append(' ')
            append(character)
            spacePending = false
        }
    }
}

/**
 * A one- or two-emoji message (MSGR-5.21-ANDROID), sent or received: the emoji at [MsgrTypography.emojiLarge], twice
 * the regular text size, with NO bubble fill or shape behind them — not even the sent bubble's MSGR-21.1 composer-look
 * entrance, whose offset, scale and fade still apply from the row outside. The meta line (time, and for a sent message
 * Sending/Sent/Delivered/Read or "Not sent · tap to retry") stays under them in the muted ink on its own surface2 pill
 * (MSGR-11.197-ANDROID), so a MSGR-29.1 chat background photo never shows straight behind it; a failed send stays a
 * tap-to-retry target.
 */
@Composable
internal fun EmojiBubble(
    message: MessageRow,
    outgoing: Boolean,
    format: ConversationFormat,
    actions: ConversationActions,
) {
    val failed = outgoing && message.status == MessageStatus.Failed
    Column(
        modifier =
        Modifier
            .widthIn(max = MsgrDimens.bubbleMaxWidth)
            .clickable(enabled = failed, role = Role.Button) { actions.onRetry(message) }
            .padding(horizontal = MsgrDimens.incomingBubbleHorizontal),
        horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start,
    ) {
        Text(
            text = remember(message.body) { largeEmojiText(message.body) },
            style = MsgrTypography.emojiLarge,
            color = MsgrColors.text,
            modifier = Modifier.testTag(ConversationTags.emojiBody(message.id)),
        )
        Box(
            modifier =
            Modifier
                .align(Alignment.End)
                .background(MsgrColors.surface2, RoundedCornerShape(MsgrDimens.emojiMetaCorner))
                .padding(horizontal = MsgrDimens.emojiMetaHorizontal, vertical = MsgrDimens.emojiMetaVertical),
        ) {
            Text(
                text = if (outgoing) format.outgoingMeta(message) else format.incomingMeta(message),
                style = MsgrTypography.meta,
                color = MsgrColors.muted,
            )
        }
    }
}
