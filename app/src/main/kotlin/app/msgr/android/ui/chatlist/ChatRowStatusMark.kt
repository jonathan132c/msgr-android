package app.msgr.android.ui.chatlist

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.ChatRowStatusDimens
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.core.chatlist.StatusMark

/**
 * The delivery mark before a chat row's preview (MSGR-31.19-ANDROID): a muted single tick described "Sending" while the
 * newest message is still on its way, a warn disc with a bar described "Not sent" once it failed (tap the message in
 * the chat to retry). Which one shows is [app.msgr.core.chatlist.ChatListFormat.statusMark]'s rule.
 */
@Composable
internal fun StatusMarkIcon(
    mark: StatusMark,
    conversationId: String,
) {
    val sending = mark == StatusMark.Sending
    val description =
        stringResource(if (sending) R.string.chat_list_status_sending else R.string.chat_list_status_failed)
    val tick = MsgrColors.muted
    val warn = MsgrColors.warn
    val onWarn = MsgrColors.onAccent
    Canvas(
        modifier =
        Modifier
            .size(ChatRowStatusDimens.size)
            .semantics { contentDescription = description }
            .testTag(statusMarkTag(conversationId)),
    ) {
        if (mark == StatusMark.Sending) {
            val path =
                Path().apply {
                    moveTo(size.width * TICK_START_X, size.height * TICK_START_Y)
                    lineTo(size.width * TICK_MID_X, size.height * TICK_MID_Y)
                    lineTo(size.width * TICK_END_X, size.height * TICK_END_Y)
                }
            val stroke = Stroke(ChatRowStatusDimens.tickStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path, tick, style = stroke)
        } else {
            drawCircle(warn)
            val width = size.width * ChatRowStatusDimens.BAR_WIDTH_FRACTION
            val left = (size.width - width) / 2f
            val barHeight = ChatRowStatusDimens.BAR_BOTTOM_FRACTION - ChatRowStatusDimens.BAR_TOP_FRACTION
            val bar = Size(width, size.height * barHeight)
            drawRect(onWarn, Offset(left, size.height * ChatRowStatusDimens.BAR_TOP_FRACTION), bar)
            drawRect(onWarn, Offset(left, size.height * ChatRowStatusDimens.DOT_TOP_FRACTION), Size(width, width))
        }
    }
}

/** The test tag of a row's sending tick or "Not sent" mark, by conversation id (ChatListTags is at its size cap). */
internal fun statusMarkTag(conversationId: String) = "chatlist.row.$conversationId.status"

private const val TICK_START_X = 0.15f
private const val TICK_START_Y = 0.55f
private const val TICK_MID_X = 0.40f
private const val TICK_MID_Y = 0.78f
private const val TICK_END_X = 0.85f
private const val TICK_END_Y = 0.25f
