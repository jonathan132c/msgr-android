package app.msgr.android.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography

/**
 * One full-width tappable text line of a bottom sheet, at least [MinTouchTarget] tall — the New-message sheet's action
 * rows and the share picker's rows share it (MSGR-11.205-ANDROID), so the two sheets cannot drift apart.
 */
@Composable
internal fun ActionRow(
    label: String,
    tag: String,
    onClick: () -> Unit,
    color: Color = MsgrColors.accent,
) {
    Text(
        text = label,
        style = MsgrTypography.bodyStrong,
        color = color,
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically)
            .testTag(tag),
    )
}
