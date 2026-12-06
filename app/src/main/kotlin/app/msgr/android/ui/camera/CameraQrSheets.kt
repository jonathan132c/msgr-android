package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.backups.SecondaryButton
import app.msgr.android.ui.devices.LinkDeviceConfirm
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.groups.GroupInvitePreview
import kotlinx.coroutines.launch

/**
 * What a msgr code's chip opens over the camera (MSGR-31.13-ANDROID), full screen inside the camera's always-secure
 * route and clear of the system bars (the camera is edge to edge). [onBack] returns to the camera; [onJoined] opens a
 * joined group's conversation. Neither Camera.dc.html nor another artboard draws these; the link sheet IS MSGR-7.2's
 * confirm screen, and the other two follow its settings layout and tokens rather than inventing one.
 */
@Composable
internal fun CameraQrSheetView(
    sheet: CameraQrSheet,
    onBack: () -> Unit,
    onJoined: (String) -> Unit,
) {
    // The sheet draws the theme background behind the status bar, so the camera's forced light icons give way.
    ThemeStatusBarIcons()
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        when (sheet) {
            // A link that went through, or one that needs a fresh code, both end back on the camera.
            is CameraQrSheet.Link ->
                LinkDeviceConfirm(sheet.confirmation, onLinked = onBack, onRescan = { onBack() }, onCancel = onBack)
            is CameraQrSheet.Group -> GroupPreview(sheet, onBack, onJoined)
            is CameraQrSheet.Safety -> SafetyResult(sheet, onBack)
        }
    }
}

/**
 * The group preview: the group's name (when known) with Join; one tap sends one join
 * (POST /groups/join/{linkId}). A 410 (or the 404 the relay answers a reset link today) from it
 * says "This invite is no longer valid" and offers no Join again ([GroupInvitePreview.Expired] is
 * terminal); a join that went through opens the conversation.
 */
@Composable
private fun GroupPreview(
    sheet: CameraQrSheet.Group,
    onBack: () -> Unit,
    onJoined: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var state by remember(sheet.linkId) { mutableStateOf<GroupInvitePreview>(GroupInvitePreview.Ready) }
    SheetColumn(sheet.name ?: stringResource(R.string.camera_qr_group_title), CameraTags.QR_GROUP, onBack) {
        val message =
            when (state) {
                GroupInvitePreview.Joining -> R.string.camera_qr_group_joining
                GroupInvitePreview.Expired -> R.string.camera_qr_group_expired
                GroupInvitePreview.Failed -> R.string.camera_qr_group_failed
                else -> null
            }
        message?.let { SheetText(stringResource(it), CameraTags.QR_GROUP_MESSAGE) }
        if (state.showsJoin) {
            PrimaryButton(
                label = stringResource(R.string.camera_qr_group_join),
                enabled = true,
                onClick = {
                    if (state.showsJoin) {
                        state = GroupInvitePreview.Joining
                        scope.launch {
                            val joined = GroupInvitePreview.after(CameraQrLookups.joinGroup(context, sheet.linkId))
                            state = joined
                            if (joined is GroupInvitePreview.Joined) onJoined(joined.groupId)
                        }
                    }
                },
                tag = CameraTags.QR_GROUP_JOIN,
            )
        }
    }
}

/** The safety-number result: the code compared with every chat, the match (or none) shown — never marked verified. */
@Composable
private fun SafetyResult(
    sheet: CameraQrSheet.Safety,
    onBack: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scan by produceState<SafetyScan?>(null, sheet.payload) {
        value = CameraQrLookups.matchSafetyNumber(context, sheet.payload)
    }
    SheetColumn(stringResource(R.string.camera_qr_safety_title), CameraTags.QR_SAFETY, onBack) {
        val text =
            when (val result = scan) {
                null -> stringResource(R.string.camera_qr_safety_checking)
                is SafetyScan.Match -> stringResource(R.string.camera_qr_safety_match, result.name)
                SafetyScan.NoMatch -> stringResource(R.string.camera_qr_safety_no_match)
                SafetyScan.Unreadable -> stringResource(R.string.camera_qr_safety_unreadable)
            }
        SheetText(text, CameraTags.QR_SAFETY_RESULT)
        Text(stringResource(R.string.camera_qr_safety_note), style = MsgrTypography.caption, color = MsgrColors.muted)
    }
}

/** A sheet's layout: the [title] heading, its [content], then "Back to camera". */
@Composable
private fun SheetColumn(
    title: String,
    tag: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.settingsRowGap)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Text(
            text = title,
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() }.testTag("$tag.title"),
        )
        content()
        SecondaryButton(
            label = stringResource(R.string.camera_qr_back),
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().testTag(CameraTags.QR_BACK),
        )
    }
}

/** A sheet's status line, announced politely as it changes. */
@Composable
private fun SheetText(
    text: String,
    tag: String,
) {
    Text(
        text = text,
        style = MsgrTypography.body,
        color = MsgrColors.text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
    )
}
