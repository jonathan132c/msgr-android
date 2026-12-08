package app.msgr.android.ui.group

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.groups.GroupFailure
import app.msgr.core.groups.GroupOutcome

/** Why a disband did not go through (MSGR-33.3-ANDROID): two distinct messages, never the generic problem dialog. */
enum class DisbandError(
    @StringRes val message: Int,
) {
    /** The relay answered 403 (or this device is no admin): "Only admins can disband this group". */
    Forbidden(R.string.group_disband_forbidden),

    /** No answer, or any other refusal: "Couldn't disband the group. Try again." */
    Failed(R.string.group_disband_failed),
}

/** The Disband row's state from [GroupInfoRoute]: the call is running ([busy]), or ended in [error]. */
data class DisbandUi(
    val busy: Boolean = false,
    val error: DisbandError? = null,
)

/** What a finished disband means for the screen (MSGR-33.3-ANDROID), pure so it is JVM-tested. */
object DisbandOutcomes {
    /**
     * Null when the group is gone and Group info returns to the chat list: [GroupOutcome.Done], or
     * [GroupFailure.NotFound] (the relay no longer had it — GroupClient's 404 already wiped it). A 403 is
     * [DisbandError.Forbidden]; anything else, including no outcome at all (a guarded throw), [DisbandError.Failed].
     */
    fun error(outcome: GroupOutcome?): DisbandError? = when (outcome) {
        GroupOutcome.Done, GroupFailure.NotFound -> null
        GroupFailure.NotAllowed -> DisbandError.Forbidden
        else -> DisbandError.Failed
    }
}

/**
 * "Disband group" (MSGR-33.3-ANDROID): the destructive 48dp row below "Leave group", drawn like it. A tap asks first —
 * [DisbandDialog]; "Cancel" closes it and calls nothing, "Disband" calls [onDisband]. While [busy] the row is disabled
 * and the running dialog is drawn by GroupInfoScreen outside the lazy list, so it shows whether or not this row is
 * composed.
 */
@Composable
internal fun DisbandButton(
    title: String,
    busy: Boolean,
    onDisband: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .height(MsgrDimens.leaveButtonHeight)
            .pressFill(SolidColor(MsgrColors.destructiveSurface), RoundedCornerShape(MsgrDimens.leaveButtonCorner))
            .clickable(enabled = !busy, role = Role.Button) { confirming = true }
            .testTag(GroupInfoTags.DISBAND),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.group_disband), style = MsgrTypography.bodyStrong, color = MsgrColors.warn)
    }
    if (confirming && !busy) {
        DisbandDialog(
            title = title,
            busy = false,
            onConfirm = {
                confirming = false
                onDisband()
            },
            onCancel = { confirming = false },
        )
    }
}

/**
 * The disband confirmation: "Disband <[title]>?", the warning, "Cancel" and a destructive "Disband". While [busy] a
 * progress indicator replaces "Disband", "Cancel" is disabled and the dialog cannot be dismissed.
 */
@Composable
internal fun DisbandDialog(
    title: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text(stringResource(R.string.group_disband_title, title)) },
        text = { Text(stringResource(R.string.group_disband_body)) },
        confirmButton = {
            if (busy) {
                DisbandProgress()
            } else {
                TextButton(
                    onClick = onConfirm,
                    modifier = Modifier.pressRaised().testTag(GroupInfoTags.DISBAND_CONFIRM),
                ) { Text(stringResource(R.string.group_disband_confirm), color = MsgrColors.warn) }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                enabled = !busy,
                modifier = Modifier.pressRaised().testTag(GroupInfoTags.DISBAND_CANCEL),
            ) { Text(stringResource(R.string.group_cancel)) }
        },
        containerColor = MsgrColors.surface,
    )
}

/** The running disband: a warn-coloured indicator named "Disbanding" for TalkBack. */
@Composable
private fun DisbandProgress() {
    val label = stringResource(R.string.group_disband_progress)
    Box(
        modifier =
        Modifier
            .size(MinTouchTarget)
            .semantics { contentDescription = label }
            .testTag(GroupInfoTags.DISBAND_PROGRESS),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = MsgrColors.warn)
    }
}

/** A failed disband's message ([DisbandError.message]) with "Close"; nothing changed on the device. */
@Composable
internal fun DisbandErrorDialog(
    error: DisbandError,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        text = { Text(stringResource(error.message), modifier = Modifier.testTag(GroupInfoTags.DISBAND_ERROR)) },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.pressRaised()) {
                Text(stringResource(R.string.group_close))
            }
        },
        containerColor = MsgrColors.surface,
    )
}
