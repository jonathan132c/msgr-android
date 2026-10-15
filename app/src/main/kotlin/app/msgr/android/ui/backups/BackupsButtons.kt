package app.msgr.android.ui.backups

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

// The Backups artboard's two button styles (MSGR-9.2-ANDROID), kept apart from BackupsScreen only for the file-size
// gate: the accent "Turn on backups" and the surface2 "Password manager" / "Print or write down".

/** The full-width accent button: 52dp, 18dp corners; drawn dimmed and semantically disabled unless [enabled]. */
@Composable
internal fun PrimaryButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.primaryButtonHeight)
            .background(MsgrColors.accent, RoundedCornerShape(MsgrDimens.primaryButtonCorner))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.rowTitle, color = MsgrColors.onAccent)
    }
}

/** A surface2 button: 48dp, 16dp corners. */
@Composable
internal fun SecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier =
        modifier
            .heightIn(min = MsgrDimens.actionButtonHeight)
            .background(MsgrColors.surface2, RoundedCornerShape(MsgrDimens.actionButtonCorner))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.bodyStrong, color = MsgrColors.text, textAlign = TextAlign.Center)
    }
}
