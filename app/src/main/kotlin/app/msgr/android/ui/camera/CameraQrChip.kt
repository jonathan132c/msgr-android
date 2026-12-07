package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.core.camera.QrPayload
import app.msgr.core.camera.QrText

/**
 * The QR code the camera last read (MSGR-31.13-ANDROID): what it is, and the [name] its label shows when one is known
 * locally ("Add <name>", "Join <group>"). [looking] is true while a tapped username is being looked up on the relay, so
 * the chip says so instead of sitting unchanged. Never prints the payload.
 */
@Immutable
class CameraQrChip(
    val payload: QrPayload,
    val name: String? = null,
    val looking: Boolean = false,
) {
    override fun toString(): String = "CameraQrChip($payload)"
}

/** The chip's visible label: the action for a msgr code, the code's own text for anything else. */
@Composable
internal fun qrChipLabel(chip: CameraQrChip): String = when (val payload = chip.payload) {
    is QrPayload.DesktopLink -> stringResource(R.string.camera_qr_link_desktop)
    is QrPayload.UsernameLink -> {
        val who = chip.name ?: payload.username
        stringResource(if (chip.looking) R.string.camera_qr_looking_up else R.string.camera_qr_add, who)
    }
    is QrPayload.GroupInvite -> {
        val unnamed = stringResource(R.string.camera_qr_group)
        stringResource(R.string.camera_qr_join, chip.name ?: unnamed)
    }
    is QrPayload.SafetyNumberCode -> stringResource(R.string.camera_qr_verify)
    // MSGR-11.222-ANDROID: CameraQr already neutralised its bidi/control characters; one line for the chip.
    is QrPayload.Other -> QrText.singleLine(payload.text)
}

/**
 * The QR chip per the ticket (Camera.dc.html does not draw it): the camera's translucent dark chip, 15dp corners, 44dp
 * tall, white 13sp weight-600 text, centred above the zoom pills. A msgr code's chip is one button named by its
 * action; any other code's chip shows its text with Copy only, and nothing else is tappable. Either way it is a polite
 * live region announcing "QR code found: <label>" when it appears — except while a tapped username is looked up
 * (MSGR-11.222-ANDROID), when it announces just "Looking up <name>…": the code was found already.
 */
@Composable
internal fun CameraQrChipView(
    chip: CameraQrChip,
    actions: CameraActions,
    style: CameraStyle,
    modifier: Modifier = Modifier,
) {
    val label = qrChipLabel(chip)
    val announcement = if (chip.looking) label else stringResource(R.string.camera_qr_found, label)
    val shape = RoundedCornerShape(CameraDimens.chipRadius)
    val other = chip.payload is QrPayload.Other
    val chrome =
        modifier
            .padding(horizontal = CameraDimens.qrChipMargin)
            .heightIn(min = CameraDimens.qrChipHeight)
    if (!other) {
        Box(
            modifier =
            chrome
                .cameraButton(announcement, shape, SolidColor(CameraDimens.chip), style, actions::onQrTap)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = CameraDimens.qrChipSide)
                .testTag(CameraTags.QR_CHIP),
            contentAlignment = Alignment.Center,
        ) { ChipText(label) }
        return
    }
    Row(
        modifier =
        chrome
            .background(CameraDimens.chip, shape)
            .semantics {
                contentDescription = announcement
                liveRegion = LiveRegionMode.Polite
            }.padding(start = CameraDimens.qrChipSide, end = CameraDimens.qrCopySide / 2)
            .testTag(CameraTags.QR_CHIP),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CameraDimens.qrChipGap),
    ) {
        ChipText(label, Modifier.weight(1f, fill = false))
        CopyButton(actions, style)
    }
}

@Composable
private fun ChipText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = CameraDimens.qrChipStyle,
        color = CameraDimens.ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** Copy, the only action on another code's chip: a 44dp-tall target around the zoom pill's selected fill. */
@Composable
private fun CopyButton(
    actions: CameraActions,
    style: CameraStyle,
) {
    val label = stringResource(R.string.camera_qr_copy)
    Box(
        modifier =
        Modifier
            .heightIn(min = CameraDimens.qrChipHeight)
            .widthIn(min = CameraDimens.qrChipHeight)
            .clickable(
                interactionSource = null,
                indication = style.pressIndication,
                role = Role.Button,
                onClick = actions::onQrCopy,
            ).semantics { contentDescription = label }
            .testTag(CameraTags.QR_COPY),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
            Modifier
                .heightIn(min = CameraDimens.qrCopyHeight)
                .background(CameraDimens.pillSelected, RoundedCornerShape(CameraDimens.qrCopyRadius))
                .padding(horizontal = CameraDimens.qrCopySide),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = label, style = CameraDimens.qrChipStyle, color = CameraDimens.pillSelectedInk)
        }
    }
}
