package app.msgr.android.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill

/**
 * The "N new messages" pill (MSGR-21.4-ANDROID) the list shows centred above the composer while messages arrive with
 * it scrolled away from the bottom: the accent fade (MSGR-27.11-ANDROID), on-accent ink, 44dp tall, the in-app
 * banner's existing "%1$d new messages" plural. A polite live region exposes its appearance and count updates to
 * accessibility services. Stateless: [count] comes from the list's [NewMessages] rule, [onClick] scrolls to the
 * newest row.
 */
@Composable
internal fun NewMessagesPill(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
        modifier
            .heightIn(min = MinTouchTarget)
            // MSGR-27.2-ANDROID: the fill grows 1dp while held, unclipped.
            .pressFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.newMessagesPillCorner))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(ConversationTags.NEW_MESSAGES)
            .padding(horizontal = MsgrDimens.newMessagesPillPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = pluralStringResource(R.plurals.in_app_banner_count, count, count),
            style = MsgrTypography.bodyStrong,
            color = MsgrColors.onAccent,
            maxLines = 1,
        )
    }
}
