package app.msgr.android.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.headerButtonPress

/**
 * The view-once photo, full screen (MSGR-5.4-ANDROID). An overlay in the SAME window as the conversation, not a
 * Dialog — a Dialog is a separate window SecureWindow does not reach — and it holds FLAG_SECURE itself (the
 * ALWAYS-SECURE list in SecureWindow's KDoc), whatever block_screenshots says. Back or the X closes it, and closing is
 * what deletes the photo ([ConversationActions.onCloseViewOnce]). The photo is decrypted into memory only.
 */
@Composable
internal fun ViewOnceViewer(
    messageId: String,
    images: AttachmentImages,
    actions: ConversationActions,
) {
    SecureWindow()
    BackHandler(onBack = actions::onCloseViewOnce)
    val bitmap by produceState<ImageBitmap?>(null, messageId) { value = images.load(messageId, 0) }
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.viewerBackground)
            // Swallow taps, so nothing behind the viewer can be reached through it.
            .pointerInput(Unit) { detectTapGestures { } }
            .testTag(ConversationTags.VIEW_ONCE_VIEWER),
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = stringResource(R.string.conversation_photo),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        val interactions = remember { MutableInteractionSource() }
        Box(
            modifier =
            Modifier
                .align(Alignment.TopEnd)
                .padding(MsgrDimens.viewerCloseInset)
                .size(MsgrDimens.headerButtonSize)
                // No clip before it: it would cut off the 1dp press growth (MSGR-27.2/MSGR-11.214-ANDROID).
                .headerButtonPress(interactions, onClick = actions::onCloseViewOnce),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ConversationIcons.close,
                contentDescription = stringResource(R.string.conversation_close_view_once),
                tint = MsgrColors.text,
            )
        }
    }
}
