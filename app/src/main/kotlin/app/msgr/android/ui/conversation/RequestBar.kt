package app.msgr.android.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressRaised

/**
 * What stands in for the composer in a message request (MSGR-5.6-ANDROID): why nothing was sent back, then Accept,
 * Block and Report. There is NO text field — nothing can be typed to a stranger until the request is accepted — and
 * Accept is the only way to the composer.
 */
@Composable
internal fun RequestBar(
    peerTitle: String,
    actions: ConversationActions,
) {
    Column(
        modifier = Modifier.barFrame(MsgrColors.surface).testTag(ConversationTags.REQUEST_BAR),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.composerGap),
    ) {
        Text(
            text = stringResource(R.string.request_prompt, peerTitle),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.requestBarGap)) {
            OutlinedAction(R.string.request_block, ConversationTags.REQUEST_BLOCK, actions::onBlockRequest)
            OutlinedAction(R.string.request_report, ConversationTags.REQUEST_REPORT, actions::onReportRequest)
            Button(
                onClick = actions::onAcceptRequest,
                shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
                colors = accentButtonColors(),
                modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = MinTouchTarget)
                    .accentFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.actionButtonCorner))
                    .testTag(ConversationTags.REQUEST_ACCEPT),
            ) {
                Text(text = stringResource(R.string.request_accept), style = MsgrTypography.bodyStrong)
            }
        }
    }
}

/** Block and Report: outlined, so Accept reads as the primary action. */
@Composable
private fun RowScope.OutlinedAction(
    label: Int,
    tag: String,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
        border = BorderStroke(MsgrDimens.chipBorder, MsgrColors.border),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MsgrColors.warn),
        modifier =
        Modifier
            .weight(1f)
            .heightIn(min = MinTouchTarget)
            .pressRaised(RoundedCornerShape(MsgrDimens.actionButtonCorner))
            .testTag(tag),
    ) {
        Text(text = stringResource(label), style = MsgrTypography.bodyStrong)
    }
}

/**
 * What stands in for the composer once the peer is blocked (MSGR-5.6-ANDROID): one line, "Reported on this device and
 * blocked" right after a Report, else "You blocked <name>". Nothing can be sent; Privacy → Blocked users unblocks.
 */
@Composable
internal fun BlockedBar(
    peerTitle: String,
    reported: Boolean,
) {
    Text(
        text =
        if (reported) {
            stringResource(R.string.request_reported)
        } else {
            stringResource(R.string.request_blocked, peerTitle)
        },
        style = MsgrTypography.body,
        color = MsgrColors.muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.barFrame(MsgrColors.surface).testTag(ConversationTags.BLOCKED_BAR),
    )
}

/** The composer's own frame, so the bars sit exactly where it would. */
private fun Modifier.barFrame(surface: Color): Modifier = this
    .fillMaxWidth()
    .background(surface)
    .padding(
        start = MsgrDimens.composerHorizontalPadding,
        top = MsgrDimens.composerTopPadding,
        end = MsgrDimens.composerHorizontalPadding,
        bottom = MsgrDimens.composerBottomPadding,
    )
