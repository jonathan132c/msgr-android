package app.msgr.android.attachments

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.content.AttachmentPointer
import java.io.ByteArrayInputStream
import java.io.IOException

/** What the send uploads for a stripped capture: whether it is a clip, and what its pointer says beyond the bytes. */
class StrippedCapture(
    val video: Boolean,
    val options: AttachmentOptions,
)

/**
 * The ONE metadata strip of every send from the camera's review (MSGR-31.19-ANDROID), run before anything is
 * encrypted or uploaded — the chat fan-out AND My story (MSGR-23.8's path reads the same capture afterwards, so it too
 * sends only stripped bytes). It replaces the capture in the encrypted [store] with its stripped copy:
 *
 * - a photo is re-encoded from its decoded bitmap ([ImageSanitizer]: upright, JPEG 85, at most
 *   [ImageSanitizer.MAX_EDGE] on the long side — or at its original size with HD on), which writes pixels only, then
 *   checked to carry none of [ImageSanitizer.METADATA_TAGS] (GPS, device, timestamps, maker note);
 * - a clip is re-muxed keeping only its audio and video tracks ([VideoRemuxer]) — its video re-encoded at the standard
 *   1280x720 when it is larger, unless HD is on and it keeps its size —, its times cleared and a leftover location or
 *   time refused.
 *
 * Throws [IOException] when it cannot strip, or when something survived, so a send never goes out with metadata.
 * Blocking file and codec work: off the main thread.
 */
class CaptureMediaStripper(
    private val store: CaptureStore,
) {
    /**
     * Strips capture [id] in place and says how to upload it, at [quality]: [CaptureQuality.Standard] (HD off) bounds
     * a photo and scales a clip; [CaptureQuality.Original] (HD on, MSGR-31.7-ANDROID) keeps both at the camera's
     * size. The metadata strip is the same either way.
     */
    fun strip(
        id: String,
        quality: CaptureQuality = CaptureQuality.Standard,
    ): StrippedCapture {
        if (store.isVideo(id)) {
            VideoRemuxer.strip(store, id, quality)
            val options = AttachmentOptions(expireAfterSendSeconds = AttachmentPointer.VIDEO_MAX_SECONDS)
            return StrippedCapture(video = true, options)
        }
        return stripPhoto(id, store.read(id), quality)
    }

    /**
     * The photo half of [strip], over [photo]'s own bytes instead of the stored ones (MSGR-31.22-ANDROID: the bytes
     * the edit list was just flattened into, still only in memory). It sanitizes FROM [photo], checks the result
     * carries no [ImageSanitizer.METADATA_TAGS] and only then does the ONE [CaptureStore.replacePhoto] — so a
     * flatten, a decode or a check that fails leaves the stored capture byte-identical.
     */
    fun stripPhoto(
        id: String,
        photo: ByteArray,
        quality: CaptureQuality = CaptureQuality.Standard,
    ): StrippedCapture {
        val source = { ByteArrayInputStream(photo) }
        val clean =
            when (quality) {
                CaptureQuality.Original -> ImageSanitizer.sanitizeOriginal(source)
                CaptureQuality.Standard -> ImageSanitizer.sanitize(source)
            }
        val jpeg = clean.open().use { it.readBytes() }
        ImageSanitizer.requireNoMetadata(jpeg)
        store.replacePhoto(id, jpeg)
        return StrippedCapture(video = false, AttachmentOptions(width = clean.width, height = clean.height))
    }

    /** What [strip] bounds a photo's long edge to at [quality]: the camera's own size, or [ImageSanitizer.MAX_EDGE]. */
    companion object {
        fun photoEdge(quality: CaptureQuality): Int = when (quality) {
            CaptureQuality.Original -> ImageSanitizer.ORIGINAL_EDGE
            CaptureQuality.Standard -> ImageSanitizer.MAX_EDGE
        }
    }
}
