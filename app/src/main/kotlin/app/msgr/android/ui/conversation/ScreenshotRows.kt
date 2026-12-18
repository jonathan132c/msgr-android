package app.msgr.android.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.messaging.MessageRow
import app.msgr.core.screenshots.ScreenshotPrivacy

/**
 * A screenshot-privacy system row (MSGR-33.9-ANDROID, part 6 (a) and (b)): "You required screenshot blocking", "<Name>
 * requires screenshot blocking", or the group's "Screenshot blocking is now required in this group" (and the stopped
 * forms), centred and muted like the disappearing-messages row, with no bubble, menu or reactions. The sentence is
 * :core's [ScreenshotPrivacy.sentence] — the SAME text the chat-list preview shows, so the two cannot drift apart.
 * A row this account sent ([outgoing]) reads "You …"; an incoming direct row names [peerTitle]; a member's group
 * system row is sent by the group itself, never an account, so it reads as the group sentence.
 */
@Composable
internal fun ScreenshotPolicyRow(
    message: MessageRow,
    outgoing: Boolean,
    peerTitle: String,
) {
    val text =
        ScreenshotPrivacy.sentence(
            kind = message.kind,
            required = ScreenshotPrivacy.requiredOf(message.body),
            name = if (outgoing) null else peerTitle,
        )
    Row(
        modifier = Modifier.fillMaxWidth().testTag(ConversationTags.message(message.id)),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.systemRowGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
        )
    }
}
