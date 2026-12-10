package app.msgr.android.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.toSize
import app.msgr.android.R
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.headerButtonPress

/**
 * A normal photo, full screen and zoomable (MSGR-5.8-ANDROID). Like [ViewOnceViewer] it is an overlay in the SAME
 * window as the conversation, never a Dialog or a navigation route: SecureWindow reaches it (and it holds FLAG_SECURE
 * itself, whatever block_screenshots says), and the message list underneath keeps its scroll position, so closing
 * returns to the same message. Pinch zooms, a double tap zooms in or back to fitted, a drag pans while zoomed
 * ([ViewerZoom] holds the limits); the zoom is also offered to accessibility services as "Zoom in" / "Zoom out" /
 * "Reset zoom". Back or the X closes it. The photo is decrypted into memory only, and closing never touches the
 * view-once teardown ([ConversationActions.onCloseViewOnce]) — a view-once photo never reaches this viewer at all.
 */
@Composable
internal fun ImageViewer(
    open: ImageOpen,
    actions: ConversationActions,
) {
    SecureWindow()
    BackHandler(onBack = actions::onCloseImage)
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.viewerBackground)
            // Swallow taps, so nothing behind the viewer can be reached through it.
            .pointerInput(Unit) { detectTapGestures { } }
            .testTag(ConversationTags.IMAGE_VIEWER),
        contentAlignment = Alignment.Center,
    ) {
        when (val load = open.load) {
            ImageLoad.Loading ->
                PhotoProgressLabel(
                    R.string.conversation_image_loading,
                    Modifier.testTag(ConversationTags.IMAGE_VIEWER_LOADING),
                )
            ImageLoad.DownloadFailed ->
                StateNote(R.string.conversation_image_download_failed, ConversationTags.IMAGE_VIEWER_FAILED) {
                    actions.onRetryImage()
                }
            ImageLoad.Unavailable ->
                StateNote(R.string.conversation_image_unavailable, ConversationTags.IMAGE_VIEWER_UNAVAILABLE)
            is ImageLoad.Ready -> ZoomableImage(load.bitmap, "${open.messageId}/${open.index}")
        }
        CloseButton(actions)
    }
}

/** The photo under its [ViewerZoom], fitted and centred again for each new [key]. */
@Composable
private fun ZoomableImage(
    bitmap: ImageBitmap,
    key: String,
) {
    var zoom by remember(key) { mutableStateOf(ViewerZoom.RESET) }
    var viewport by remember { mutableStateOf(Size.Zero) }
    val zoomIn = stringResource(R.string.conversation_zoom_in)
    val zoomOut = stringResource(R.string.conversation_zoom_out)
    val reset = stringResource(R.string.conversation_zoom_reset)
    Image(
        bitmap = bitmap,
        contentDescription = stringResource(R.string.conversation_photo),
        contentScale = ContentScale.Fit,
        modifier =
        Modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it.toSize() }
            // Gestures read the untransformed viewport's coordinates: they sit before the layer that scales the image.
            .pointerInput(key) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    zoom = zoom.transformed(viewport, centroid, pan, gestureZoom)
                }
            }.pointerInput(key) {
                detectTapGestures(onDoubleTap = { tap -> zoom = zoom.toggled(viewport, tap) })
            }.graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            }.testTag(ConversationTags.IMAGE_VIEWER_IMAGE)
            .semantics {
                viewerScale = zoom.scale
                viewerOffset = zoom.offset
                customActions =
                    listOf(
                        CustomAccessibilityAction(zoomIn) {
                            zoom = zoom.stepped(viewport, ViewerZoom.STEP)
                            true
                        },
                        CustomAccessibilityAction(zoomOut) {
                            zoom = zoom.stepped(viewport, 1f / ViewerZoom.STEP)
                            true
                        },
                        CustomAccessibilityAction(reset) {
                            zoom = ViewerZoom.RESET
                            true
                        },
                    )
            },
    )
}

/** Loading, a failed download (with "Try again" when [onRetry] is given) or an image that cannot be shown. */
@Composable
private fun StateNote(
    text: Int,
    tag: String,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.padding(MsgrDimens.viewerStatePadding).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.viewerStateGap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(text),
            style = MsgrTypography.body,
            color = MsgrColors.text,
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            Box(
                modifier =
                Modifier
                    .heightIn(min = MinTouchTarget)
                    // No clip before the clickable: it would cut off the indication's 1dp growth (MSGR-27.2-ANDROID).
                    .clickable(role = Role.Button, onClick = onRetry)
                    .padding(horizontal = MsgrDimens.viewerStatePadding)
                    .testTag(ConversationTags.IMAGE_VIEWER_RETRY),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.conversation_image_retry),
                    style = MsgrTypography.bodyStrong,
                    color = MsgrColors.accent,
                )
            }
        }
    }
}

/** The 44dp X in the top-end corner, as on the view-once viewer. */
@Composable
private fun BoxScope.CloseButton(actions: ConversationActions) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier =
        Modifier
            .align(Alignment.TopEnd)
            .padding(MsgrDimens.viewerCloseInset)
            .size(MsgrDimens.headerButtonSize)
            // No clip before it: it would cut off the 1dp press growth (MSGR-27.2/MSGR-11.214-ANDROID).
            .headerButtonPress(interactions, onClick = actions::onCloseImage)
            .testTag(ConversationTags.IMAGE_VIEWER_CLOSE),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ConversationIcons.close,
            contentDescription = stringResource(R.string.conversation_close_image),
            tint = MsgrColors.text,
        )
    }
}

/**
 * The viewer's current scale, exposed to tests (MSGR-5.8-ANDROID) so zoom is asserted as a measured change, not as
 * the presence of a node.
 */
val ViewerScale = SemanticsPropertyKey<Float>("ViewerScale")

/** The viewer's current pan offset in px, exposed to tests like [ViewerScale]. */
val ViewerOffset = SemanticsPropertyKey<Offset>("ViewerOffset")

private var SemanticsPropertyReceiver.viewerScale by ViewerScale
private var SemanticsPropertyReceiver.viewerOffset by ViewerOffset
