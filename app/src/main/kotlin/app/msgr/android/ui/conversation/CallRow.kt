package app.msgr.android.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.messaging.MessageRow

/**
 * A call system row (MSGR-8.2-ANDROID): centred and muted like the timer row, the handset then :core's one wording —
 * "Missed voice call", "Voice call · 1:05" (the chat-list preview says the same). An unreadable body reads as an ended
 * voice call of 0:00 rather than hiding the row.
 */
@Composable
internal fun CallRow(message: MessageRow) {
    val record = CallRecord.fromBody(message.body) ?: CallRecord(CallOutcome.Ended, video = false)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(ConversationTags.message(message.id)),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.systemRowGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (record.video) ConversationIcons.video else ConversationIcons.phone,
            contentDescription = null,
            tint = if (record.outcome == CallOutcome.Missed) MsgrColors.warn else MsgrColors.muted,
        )
        Text(text = record.summary(), style = MsgrTypography.caption, color = MsgrColors.muted)
    }
}
