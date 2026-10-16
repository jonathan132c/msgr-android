package app.msgr.android.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.backups.SecondaryButton
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

// The link flow's two pure screens (MSGR-7.2-ANDROID): the scanner page and the confirm page. LinkDeviceRoute owns
// the state; these only render it, so instrumented tests drive them without a camera or a network.

/**
 * "Link a device": the viewfinder [scanner] slot, a hint, a [notice] after a failed link (asking for a fresh code), and
 * — after a code that is not a link code — why.
 */
@Composable
fun LinkDeviceScanScreen(
    invalid: Boolean,
    onBack: () -> Unit,
    notice: String? = null,
    scanner: @Composable () -> Unit,
) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .testTag(LinkedDevicesTags.SCAN_ROOT),
    ) {
        BackHeader(stringResource(R.string.link_scan_title), stringResource(R.string.link_scan_back), onBack)
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
        ) {
            Text(stringResource(R.string.link_scan_hint), style = MsgrTypography.body, color = MsgrColors.muted)
            scanner()
            notice?.let {
                Text(
                    text = it,
                    style = MsgrTypography.caption,
                    color = MsgrColors.warn,
                    modifier =
                    Modifier
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag(LinkedDevicesTags.SCAN_NOTICE),
                )
            }
            if (invalid) {
                Text(
                    text = stringResource(R.string.link_scan_invalid),
                    style = MsgrTypography.caption,
                    color = MsgrColors.warn,
                    modifier =
                    Modifier
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag(LinkedDevicesTags.SCAN_INVALID),
                )
            }
        }
    }
}

/** What the confirm page shows: the editable [name], a [notice] after a failed link, and [busy] while linking. */
data class LinkConfirmUiState(
    val name: String,
    val notice: String? = null,
    val busy: Boolean = false,
)

/**
 * "Link this device?" — the device-name field (default "New device") and "Link this device". Its route holds it under
 * SecureWindow (FLAG_SECURE): confirming hands the new device this account's keys.
 */
@Composable
fun LinkDeviceConfirmScreen(
    state: LinkConfirmUiState,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(LinkedDevicesTags.CONFIRM_ROOT),
    ) {
        BackHeader(stringResource(R.string.link_confirm_title), stringResource(R.string.link_cancel), onCancel)
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
        ) {
            Text(stringResource(R.string.link_confirm_body), style = MsgrTypography.body, color = MsgrColors.muted)
            OutlinedTextField(
                value = state.name,
                onValueChange = onNameChange,
                enabled = !state.busy,
                singleLine = true,
                label = { Text(stringResource(R.string.link_device_name)) },
                textStyle = MsgrTypography.body,
                modifier = Modifier.fillMaxWidth().testTag(LinkedDevicesTags.DEVICE_NAME),
            )
            state.notice?.let {
                Text(
                    text = it,
                    style = MsgrTypography.caption,
                    color = MsgrColors.warn,
                    modifier =
                    Modifier
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag(LinkedDevicesTags.CONFIRM_NOTICE),
                )
            }
            PrimaryButton(
                label = stringResource(R.string.link_confirm),
                enabled = !state.busy,
                onClick = onConfirm,
                tag = LinkedDevicesTags.CONFIRM,
            )
            SecondaryButton(
                label = stringResource(R.string.link_cancel),
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().testTag(LinkedDevicesTags.CANCEL),
            )
        }
    }
}

/** A settings header: a 44dp back target described by [backLabel], and the [title] heading. */
@Composable
private fun BackHeader(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.settingsHeaderHeight)
            .padding(horizontal = MsgrDimens.settingsHeaderHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsHeaderGap),
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.backButtonSize)
                .heightIn(min = MsgrDimens.backButtonSize)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(LinkedDevicesTags.SCAN_BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = backLabel,
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = title,
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}
