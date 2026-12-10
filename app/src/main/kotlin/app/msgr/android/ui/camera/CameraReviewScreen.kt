package app.msgr.android.ui.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.exifinterface.media.ExifInterface
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.CameraDimens
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * The review placeholder (MSGR-31.3-ANDROID; MSGR-31.7 replaces it): capture [captureId] decrypted from the capture
 * cache and shown with Back and Close. Always FLAG_SECURE. Back (and the system Back) discards the capture and returns
 * to the camera; Close discards it and leaves the camera. Either way the encrypted file is deleted at once.
 */
@Composable
fun CameraReviewRoute(
    captureId: String,
    onBack: () -> Unit,
    onClose: () -> Unit,
    io: CoroutineDispatcher = Dispatchers.IO,
    onPostStory: ((String) -> Unit)? = null,
) {
    SecureWindow()
    CameraStatusBarIcons()
    val context = LocalContext.current.applicationContext
    val store = remember(context) { CaptureStore(context) }
    val photo by produceState<ReviewPhoto>(ReviewPhoto.Loading, captureId) {
        value = withContext(io) { loadCapture(store, captureId) }
    }
    // A capture is deleted as it is discarded, on [io] (CaptureStore is blocking file I/O) and on a process-lived
    // scope, so leaving the screen cannot cancel the unlink.
    val discard = { CaptureDiscards.scope.launch(io) { store.delete(captureId) } }
    val back = {
        discard()
        onBack()
    }
    val close = {
        discard()
        onClose()
    }
    BackHandler(onBack = back)
    CameraReviewScreen(photo, onBack = back, onClose = close, onPostStory = onPostStory?.let { { it(captureId) } })
}

/** The stateless review: the photo fitted over black, Back to camera at the start and Close at the end. */
@Composable
fun CameraReviewScreen(
    photo: ReviewPhoto,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onPostStory: (() -> Unit)? = null,
) {
    val style = CameraStyle(rememberMotionEnabled(), LocalIndication.current)
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(CameraDimens.background)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag(CameraTags.REVIEW),
    ) {
        when (photo) {
            is ReviewPhoto.Shown ->
                Image(
                    bitmap = photo.image,
                    contentDescription = stringResource(R.string.camera_review_photo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().testTag(CameraTags.REVIEW_IMAGE),
                )
            // MSGR-31.5-ANDROID: a clip is never decoded here; MSGR-31.7's review plays it.
            ReviewPhoto.Video ->
                Text(
                    text = stringResource(R.string.camera_review_video),
                    style = CameraDimens.modeStyle,
                    color = CameraDimens.ink,
                    modifier = Modifier.align(Alignment.Center).testTag(CameraTags.REVIEW_VIDEO),
                )
            ReviewPhoto.Failed ->
                Text(
                    text = stringResource(R.string.camera_review_failed),
                    style = CameraDimens.modeStyle,
                    color = CameraDimens.ink,
                    modifier = Modifier.align(Alignment.Center).testTag(CameraTags.REVIEW_FAILED),
                )
            ReviewPhoto.Loading -> ReviewLoading(style, Modifier.align(Alignment.Center))
        }
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = CameraDimens.topRowTop)
                .padding(horizontal = CameraDimens.topRowSide),
        ) {
            ReviewButton(CameraIcons.back, stringResource(R.string.camera_review_back), style, onBack)
            Spacer(Modifier.weight(1f))
            ReviewButton(CameraIcons.close, stringResource(R.string.camera_review_close), style, onClose)
        }
        if (onPostStory != null && (photo is ReviewPhoto.Shown || photo == ReviewPhoto.Video)) {
            TextButton(onClick = onPostStory, modifier = Modifier.align(Alignment.BottomCenter)) {
                Text(stringResource(R.string.story_media_send_to), color = CameraDimens.ink)
            }
        }
    }
}

/**
 * While the capture decrypts (MSGR-11.221): an announced white progress indicator instead of a blank black screen.
 * With motion off it is a still arc rather than a spinning one — it still says "working", without animating.
 */
@Composable
private fun ReviewLoading(
    style: CameraStyle,
    modifier: Modifier,
) {
    val description = stringResource(R.string.camera_review_loading)
    val tagged =
        modifier
            .semantics { contentDescription = description }
            .testTag(CameraTags.REVIEW_LOADING)
    if (style.motion) {
        CircularProgressIndicator(modifier = tagged, color = CameraDimens.ink)
    } else {
        CircularProgressIndicator(
            progress = { CameraDimens.REVIEW_LOADING_STILL_ARC },
            modifier = tagged,
            color = CameraDimens.ink,
        )
    }
}

/** A top-row chip; it grows 1dp while held like the camera's own controls, and not at all with motion off. */
@Composable
private fun ReviewButton(
    icon: ImageVector,
    label: String,
    style: CameraStyle,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .size(CameraDimens.reviewButton)
            .cameraButton(label, RoundedCornerShape(CameraDimens.chipRadius), SolidColor(CameraDimens.chip), style) {
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = CameraDimens.ink)
    }
}

/** Where a discarded capture's delete runs: alive as long as the process, so a popped review cannot cancel it. */
private object CaptureDiscards {
    val scope = CoroutineScope(SupervisorJob())
}

/** Decrypts and decodes capture [id] off the main thread; any failure is the Failed state, logged as an event. */
private fun loadCapture(
    store: CaptureStore,
    id: String,
): ReviewPhoto = try {
    if (store.isVideo(id)) {
        ReviewPhoto.Video
    } else {
        decodeCapture(store.read(id))?.let { ReviewPhoto.Shown(it.asImageBitmap()) } ?: ReviewPhoto.Failed
    }
} catch (
    // detekt TooGenericExceptionCaught: a missing file, a decrypt failure (GeneralSecurityException inside IOException)
    // or a bad id all show the same "could not be opened".
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "capture_review_failed", e)
    ReviewPhoto.Failed
}

/**
 * The capture's JPEG decoded at most [maxEdge] pixels on its long side and turned upright by its EXIF orientation;
 * null when the bytes are not an image.
 */
internal fun decodeCapture(
    bytes: ByteArray,
    maxEdge: Int = MAX_EDGE,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val decoded =
        bounds
            .takeIf { it.outWidth > 0 && it.outHeight > 0 }
            ?.let { captureSampleSize(it.outWidth, it.outHeight, maxEdge) }
            ?.let { sample -> BitmapFactory.Options().apply { inSampleSize = sample } }
            ?.let { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            ?: return null
    val degrees = ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees
    val turn = Matrix().apply { postRotate(degrees.toFloat()) }
    return if (degrees == 0) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, turn, true)
}

/** The power-of-two sample that brings a [width] x [height] image to at most [maxEdge] on its long side. */
internal fun captureSampleSize(
    width: Int,
    height: Int,
    maxEdge: Int,
): Int {
    var sample = 1
    while (maxOf(width, height) / sample > maxEdge) sample *= 2
    return sample
}

private const val LOG_TAG = "msgr.camera"
private const val MAX_EDGE = 2048
