package app.msgr.android.ui.contact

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.backups.LoadingSpinner
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/**
 * The contact profile's two not-ready states (MSGR-11.90-ANDROID), composed by ContactProfileRoute INSTEAD of
 * [ContactProfileScreen] until msgr.db's conversation row has been read: a spinner while msgr.db opens or the row is
 * read, and — once the open finished without a store ([failed]) — "Could not load this contact" with a "Try again"
 * ([onRetry]) at least [MsgrDimens.contactProfileRowMinHeight] tall. Neither shows a title or "Block …": nothing can
 * name the contact yet. Back stays where the profile has it.
 */
@Composable
internal fun ContactProfileStatus(
    failed: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
) {
    // Not tagged ROOT: that tag means the profile itself is on screen.
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.contactSectionGap),
    ) {
        StatusHeader(onBack)
        if (failed) {
            LoadFailed(onRetry)
        } else {
            LoadingSpinner(description = stringResource(R.string.contact_loading), tag = ContactProfileTags.LOADING)
        }
    }
}

@Composable
private fun StatusHeader(onBack: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.contactHeaderHeight)
            .padding(horizontal = MsgrDimens.contactHeaderPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.contactProfileRowMinHeight)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(ContactProfileTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(ContactIcons.back, contentDescription = stringResource(R.string.contact_back), tint = MsgrColors.text)
        }
    }
}

/** msgr.db could not be opened: why, announced, and the one way on — "Try again". */
@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.screenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.contactSectionGap),
    ) {
        Text(
            text = stringResource(R.string.contact_load_failed),
            style = MsgrTypography.body,
            color = MsgrColors.warn,
            modifier =
            Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(ContactProfileTags.LOAD_FAILED),
        )
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MsgrDimens.contactProfileRowMinHeight)
                .clip(RoundedCornerShape(MsgrDimens.contactBlockCorner))
                .background(MsgrColors.surface)
                .clickable(role = Role.Button, onClick = onRetry)
                .testTag(ContactProfileTags.RETRY),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.contact_retry), style = MsgrTypography.bodyStrong, color = MsgrColors.accent)
        }
    }
}
