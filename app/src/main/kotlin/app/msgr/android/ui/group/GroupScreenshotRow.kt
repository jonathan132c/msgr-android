@file:Suppress("MatchingDeclarationName")

package app.msgr.android.ui.group

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.msgr.android.R
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrSwitchVisual
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.screenshotRowCaptionGap

/**
 * The group's screenshot switch as Group info draws it (MSGR-33.9-ANDROID): [on] is the value shown — the route's
 * optimistic pick while its PATCH is in flight, else the stored flag — and [refused] is set once the relay answered 403
 * (the switch is back to the stored value and the row says why, under its own tag).
 */
data class GroupScreenshotUi(
    val on: Boolean? = null,
    val refused: Boolean = false,
)

/**
 * "Require screenshot blocking" in Permissions (MSGR-33.9-ANDROID): a switch row, enabled only for an admin
 * ([canChange]); a member sees it disabled with "Only admins can change this". After a 403 ([refused]) the same words
 * show under the row's refused tag, and the route has already put the switch back. At least 44dp tall; the whole row is
 * the toggle (Role.Switch).
 */
@Composable
internal fun GroupScreenshotRow(
    stored: Boolean,
    canChange: Boolean,
    ui: GroupScreenshotUi,
    onToggle: (Boolean) -> Unit,
) {
    val shown = ui.on ?: stored
    val press = remember { MutableInteractionSource() }
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .alpha(if (canChange) 1f else DISABLED_CONTENT_ALPHA)
            .toggleable(
                value = shown,
                enabled = canChange,
                interactionSource = press,
                indication = LocalIndication.current,
                role = Role.Switch,
                onValueChange = onToggle,
            ).padding(horizontal = MsgrDimens.groupRowPadding)
            .testTag(GroupInfoTags.SCREENSHOTS),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupRowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(vertical = MsgrDimens.screenshotRowCaptionGap),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.screenshotRowCaptionGap),
        ) {
            Text(
                text = stringResource(R.string.screenshot_require_title),
                style = MsgrTypography.body,
                color = MsgrColors.text,
            )
            when {
                ui.refused ->
                    Text(
                        text = stringResource(R.string.screenshot_admins_only),
                        style = MsgrTypography.caption,
                        color = MsgrColors.warn,
                        modifier = Modifier.testTag(GroupInfoTags.SCREENSHOTS_REFUSED),
                    )
                !canChange ->
                    Text(
                        text = stringResource(R.string.screenshot_admins_only),
                        style = MsgrTypography.caption,
                        color = MsgrColors.muted,
                        modifier = Modifier.testTag(GroupInfoTags.SCREENSHOTS_ADMINS_ONLY),
                    )
                else ->
                    Text(
                        text = stringResource(R.string.screenshot_require_caption),
                        style = MsgrTypography.caption,
                        color = MsgrColors.muted,
                    )
            }
        }
        MsgrSwitchVisual(checked = shown, interactions = press)
    }
}
