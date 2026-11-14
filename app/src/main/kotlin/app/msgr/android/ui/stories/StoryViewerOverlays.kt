package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.storyViewerChip
import app.msgr.android.ui.theme.storyViewerChipBottom
import app.msgr.android.ui.theme.storyViewerChipPadding
import app.msgr.android.ui.theme.storyViewerChipRadius
import app.msgr.android.ui.theme.storyViewerInk
import app.msgr.core.conversation.MessageLinks
import java.net.URI

/**
 * The More options menu (MSGR-23.11-ANDROID): "Go to chat", opening the author's 1:1 or the group's conversation. A
 * popup is its own window, which the viewer's FLAG_SECURE does not reach, so it asks for its own.
 */
@Composable
internal fun StoryViewerMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onGoToChat: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.story_viewer_go_to_chat), style = MsgrTypography.body) },
            onClick = onGoToChat,
            modifier = Modifier.testTag(StoryViewerTags.GO_TO_CHAT),
        )
    }
}

/**
 * A story's link: a chip naming its host; a tap asks "Open <host>?" and only then opens the URL in the browser
 * through [LocalUriHandler] (LinkedBody's idiom), re-checked by MessageLinks.isOpenable at the open and a missing
 * browser swallowed. [onDialog] reports the dialog open/closed so the story pauses behind it.
 */
@Composable
internal fun StoryLinkChip(
    url: String,
    modifier: Modifier,
    onDialog: (Boolean) -> Unit,
) {
    val host = remember(url) { runCatching { URI(url).host }.getOrNull() } ?: return
    var asking by remember { mutableStateOf(false) }
    val report by rememberUpdatedState(onDialog)
    // A chip that leaves with its dialog open (the story moved on or expired) must not leave the story paused.
    DisposableEffect(Unit) { onDispose { if (asking) report(false) } }
    val uriHandler = LocalUriHandler.current
    Text(
        text = host,
        style = MsgrTypography.bodyStrong,
        color = MsgrColors.storyViewerInk,
        modifier =
        modifier
            .padding(bottom = MsgrDimens.storyViewerChipBottom)
            .heightIn(min = MinTouchTarget)
            .clip(RoundedCornerShape(MsgrDimens.storyViewerChipRadius))
            .background(MsgrColors.storyViewerChip)
            .clickable(role = Role.Button) {
                asking = true
                onDialog(true)
            }.padding(MsgrDimens.storyViewerChipPadding)
            .testTag(StoryViewerTags.LINK),
    )
    if (!asking) return
    val close = {
        asking = false
        onDialog(false)
    }
    AlertDialog(
        onDismissRequest = close,
        text = { Text(stringResource(R.string.story_viewer_open_link, host), style = MsgrTypography.body) },
        confirmButton = {
            TextButton(
                onClick = {
                    close()
                    if (MessageLinks.isOpenable(url)) runCatching { uriHandler.openUri(url) }
                },
            ) { Text(stringResource(R.string.story_viewer_open)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.story_viewer_cancel)) } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}
