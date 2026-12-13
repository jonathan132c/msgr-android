package app.msgr.android.ui.camera

import androidx.compose.ui.graphics.asImageBitmap
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.decodeCapture
import app.msgr.android.log.MsgrLogger

/**
 * Decrypts and decodes capture [id] off the main thread (moved out of CameraReviewScreen.kt, MSGR-31.22-ANDROID, which
 * the file-size gate holds to its cap); any failure is the Failed state, logged as an event.
 */
internal fun loadCapture(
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

private const val LOG_TAG = "msgr.camera"
