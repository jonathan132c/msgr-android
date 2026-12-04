package app.msgr.android.ui.backups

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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill

// The Backups artboard's two button styles (MSGR-9.2-ANDROID), kept apart from BackupsScreen only for the file-size
// gate: the accent "Turn on backups" and the surface2 "Password manager" / "Print or write down". The restore screen
// uses the same two (MSGR-11.30-ANDROID), so setup and restore share one sizing, shape and semantics.
//
// In both, alpha comes BEFORE background (MSGR-11.30-ANDROID): a graphics layer only affects what is drawn after it in
// the chain, so the other order dimmed the label but left the fill at full strength — disabled, yet looking tappable.

/**
 * The full-width accent button: 52dp, 18dp corners, filled with the shared accent fade (MSGR-27.11-ANDROID); fill and
 * label dimmed and disabled unless [enabled].
 */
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
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .pressFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.primaryButtonCorner), enabled = enabled)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.rowTitle, color = MsgrColors.onAccent)
    }
}

/**
 * A secondary button: 48dp, 16dp corners, filled with the shared neutral fade (MSGR-27.18-ANDROID). Disabled unless
 * [enabled]: then flat surface2, fill and label dimmed, and no press growth.
 */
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
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .pressFill(
                if (enabled) neutralFillBrush() else SolidColor(MsgrColors.surface2),
                RoundedCornerShape(MsgrDimens.actionButtonCorner),
                enabled = enabled,
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.bodyStrong, color = MsgrColors.text, textAlign = TextAlign.Center)
    }
}
