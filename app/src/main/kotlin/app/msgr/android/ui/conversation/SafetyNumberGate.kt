package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush

/**
 * What stands in for the composer while a VERIFIED contact's identity key changed and the user has not accepted the
 * new one (MSGR-2.6-ANDROID): the change, an explicit "Accept new safety number", and "View" to compare the new
 * number first. Nothing can be typed or sent until the user accepts.
 */
@Composable
internal fun SafetyNumberGate(
    peerTitle: String,
    actions: ConversationActions,
) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .background(MsgrColors.surface)
            .padding(
                start = MsgrDimens.composerHorizontalPadding,
                top = MsgrDimens.composerTopPadding,
                end = MsgrDimens.composerHorizontalPadding,
                bottom = MsgrDimens.composerBottomPadding,
            ).testTag(ConversationTags.SAFETY_NUMBER_GATE),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.composerGap),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.systemRowGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = ConversationIcons.safetyNumber, contentDescription = null, tint = MsgrColors.warn)
            Text(
                text = stringResource(R.string.safety_number_changed_notice, peerTitle),
                style = MsgrTypography.body,
                color = MsgrColors.text,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier =
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .clickable(role = Role.Button, onClick = actions::onOpenSafetyNumber)
                    .padding(horizontal = MsgrDimens.composerGap),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.safety_number_view),
                    style = MsgrTypography.bodyStrong,
                    color = MsgrColors.accent,
                )
            }
        }
        Button(
            onClick = actions::onAcceptSafetyNumber,
            shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
            colors = accentButtonColors(),
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MinTouchTarget)
                .accentFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.actionButtonCorner))
                .testTag(ConversationTags.ACCEPT_SAFETY_NUMBER),
        ) {
            Text(text = stringResource(R.string.safety_number_accept), style = MsgrTypography.bodyStrong)
        }
    }
}
