package app.msgr.android.attachments

import android.graphics.Bitmap
import androidx.compose.runtime.staticCompositionLocalOf
import app.msgr.android.log.MsgrLogger
import app.msgr.android.push.await
import app.msgr.core.camera.BlurRules
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PxRect
import app.msgr.core.log.Logger
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Where the faces of a captured photo are (MSGR-31.9-ANDROID): [find] answers a normalized rectangle per face in the
 * upright photo, in detection order. The seam is [LocalFaceFinder]; production never replaces it. An implementation
 * answers an empty list when it finds none and null when it failed or timed out (review round 1: the review tells the
 * user, instead of a failure looking like "no faces").
 */
fun interface FaceFinder {
    suspend fun find(upright: Bitmap): List<NormRect>?
}

/** The review's face finder. A test supplies a fake through it (like `CameraEditProbe`); production never does. */
val LocalFaceFinder = staticCompositionLocalOf<FaceFinder> { MlKitFaceFinder() }

/**
 * ML Kit's BUNDLED face detector on the device (the `com.google.mlkit:face-detection` artifact — its model is in the
 * APK, nothing is downloaded and no request is made), run once over one photo held in memory. Nothing it finds is
 * stored, logged or sent: a failure logs the event name `face_detect_failed` and a timeout `face_detect_timeout`,
 * never a count or a rectangle, and both answer null. [detect] is the detector's raw pixel boxes (the seam a
 * test uses to make it fail or hang); [timeoutMs] bounds it.
 */
internal class MlKitFaceFinder(
    private val logger: Logger = MsgrLogger,
    private val timeoutMs: Long = DETECT_TIMEOUT_MS,
    private val detect: suspend (Bitmap) -> List<PxRect> = { detectOnDevice(it) },
) : FaceFinder {
    // detekt TooGenericExceptionCaught: ML Kit's task failures are arbitrary exceptions; every one is the same event.
    // SwallowedException: a timeout carries nothing to log (event names only), and a failure is logged with its type.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    override suspend fun find(upright: Bitmap): List<NormRect>? = try {
        val boxes = withTimeout(timeoutMs) { detect(upright) }
        BlurRules.fromDetections(boxes, upright.width, upright.height)
    } catch (e: TimeoutCancellationException) {
        logger.warn(LOG_TAG, "face_detect_timeout")
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.error(LOG_TAG, "face_detect_failed", e)
        null
    }

    companion object {
        /** The most a detection may take before it is given up (the review then says the faces could not be found). */
        const val DETECT_TIMEOUT_MS = 10_000L

        private const val LOG_TAG = "msgr.camera"
    }
}

/** The pixel boxes ML Kit finds in [upright], on [work]; the detector is closed whatever happens. */
private suspend fun detectOnDevice(
    upright: Bitmap,
    work: CoroutineDispatcher = Dispatchers.Default,
): List<PxRect> = withContext(work) {
    val options =
        FaceDetectorOptions
            .Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .build()
    val client = FaceDetection.getClient(options)
    try {
        // ML Kit reads pixels, which a hardware bitmap does not give; a copy is made (and dropped) only for that case.
        val copy = if (upright.config == Bitmap.Config.HARDWARE) upright.copy(Bitmap.Config.ARGB_8888, false) else null
        try {
            client.process(InputImage.fromBitmap(copy ?: upright, 0)).await().map { face ->
                val box = face.boundingBox
                PxRect(box.left, box.top, box.right, box.bottom)
            }
        } finally {
            copy?.recycle()
        }
    } finally {
        client.close()
    }
}
