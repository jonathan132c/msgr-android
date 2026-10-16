package app.msgr.android.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.backups.SecondaryButton
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/** The first GET /devices is still running (MSGR-11.31): a spinner, announced, in place of the list. */
@Composable
internal fun Loading() {
    val description = stringResource(R.string.devices_loading)
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(vertical = MsgrDimens.rowCaptionVerticalPadding)
            .semantics { contentDescription = description }
            .testTag(LinkedDevicesTags.LOADING),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = MsgrColors.accent)
    }
}

/** The first GET /devices failed and nothing is cached (MSGR-11.31): why, and "Try again". */
@Composable
internal fun LoadFailed(onRetry: () -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .testTag(LinkedDevicesTags.LOAD_FAILED),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Text(
            text = stringResource(R.string.devices_load_failed),
            style = MsgrTypography.body,
            color = MsgrColors.warn,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        SecondaryButton(
            label = stringResource(R.string.devices_retry),
            onClick = onRetry,
            modifier = Modifier.fillMaxWidth().testTag(LinkedDevicesTags.RETRY),
        )
    }
}
