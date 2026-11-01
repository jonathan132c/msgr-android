package app.msgr.android.ui.backups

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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

// The Backups screen's two not-ready states (MSGR-11.30-ANDROID), kept apart from BackupsScreen only for the file-size
// gate. Neither shows "Save your recovery key" nor offers Continue: until msgr.db's settings are read, nothing can say
// whether backups are already on, and reaching the key step would let "Turn on backups" overwrite a stored key.

/** msgr.db's settings are still being read: a spinner, announced, in place of the steps. */
@Composable
internal fun LoadingStep() {
    LoadingSpinner(description = stringResource(R.string.backups_loading), tag = BackupsTags.LOADING)
}

/**
 * The one full-width, announced accent spinner shown while a screen's first read runs (MSGR-11.34-ANDROID).
 * Backups' [LoadingStep] and Linked devices' `Loading` share it so the two cannot drift apart; Add members' confirm
 * sheet shows it while an add runs (MSGR-11.65-ANDROID).
 */
@Composable
internal fun LoadingSpinner(description: String, tag: String) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(vertical = MsgrDimens.rowCaptionVerticalPadding)
            .semantics { contentDescription = description }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = MsgrColors.accent)
    }
}

/** msgr.db could not be opened: why, announced; the bottom action is "Try again" ([BackupsActions.onRetry]). */
@Composable
internal fun ErrorStep() {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(BackupsTags.ERROR),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Text(
            text = stringResource(R.string.backups_error_title),
            style = MsgrTypography.title,
            color = MsgrColors.warn,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.backups_error_body),
            style = MsgrTypography.backupsIntro,
            color = MsgrColors.muted,
        )
    }
}
