package app.msgr.android.ui.contact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.contactProfileRowMinHeight
import app.msgr.android.ui.theme.contactRowGap
import app.msgr.android.ui.theme.contactRowPadding
import app.msgr.android.ui.theme.screenshotRowCaptionGap

/**
 * "Require screenshot blocking" (MSGR-33.9-ANDROID), below "Disappearing messages" on a contact's profile: a row,
 * at least [MsgrDimens.contactProfileRowMinHeight] (48dp) tall, whose caption says what it does — "People whose device
 * allows screenshots can't open this chat until they turn on Block screenshots." The whole row is the toggle
 * (Role.Switch), like Mute notifications; [required] is this account's stored requirement of the peer, so the switch
 * follows a toggle made on another of its devices.
 */
@Composable
internal fun ScreenshotRequirementRow(
    required: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.contactProfileRowMinHeight)
            .toggleable(value = required, role = Role.Switch, onValueChange = onToggle)
            .padding(horizontal = MsgrDimens.contactRowPadding)
            .testTag(ContactProfileTags.SCREENSHOTS),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.contactRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.screenshotRowCaptionGap),
        ) {
            Text(
                text = stringResource(R.string.screenshot_require_title),
                style = MsgrTypography.body,
                color = MsgrColors.text,
            )
            Text(
                text = stringResource(R.string.screenshot_require_caption),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
            )
        }
        // The value, like Mute notifications' "On" / "Off": the row itself is the one switch node.
        Text(
            text = stringResource(if (required) R.string.contact_on else R.string.contact_off),
            style = MsgrTypography.body,
            color = if (required) MsgrColors.accent else MsgrColors.muted,
        )
    }
}
