package app.msgr.android.attachments

import app.msgr.core.attachments.AttachmentOptions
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
 * - a photo is re-encoded from its decoded bitmap ([ImageSanitizer]: upright, at most [ImageSanitizer.MAX_EDGE] on the
 *   long side, JPEG 85), which writes pixels only, then checked to carry none of [ImageSanitizer.METADATA_TAGS] (GPS,
 *   device, timestamps, maker note);
 * - a clip is re-muxed keeping only its audio and video tracks ([VideoRemuxer]) — its video re-encoded at the standard
 *   1280x720 when it is larger —, its times cleared and a leftover location or time refused.
 *
 * Throws [IOException] when it cannot strip, or when something survived, so a send never goes out with metadata.
 * Blocking file and codec work: off the main thread.
 */
class CaptureMediaStripper(
    private val store: CaptureStore,
) {
    /** Strips capture [id] in place and says how to upload it. */
    fun strip(id: String): StrippedCapture {
        if (store.isVideo(id)) {
            VideoRemuxer.strip(store, id)
            val options = AttachmentOptions(expireAfterSendSeconds = AttachmentPointer.VIDEO_MAX_SECONDS)
            return StrippedCapture(video = true, options)
        }
        val original = store.read(id)
        val clean = ImageSanitizer.sanitize { ByteArrayInputStream(original) }
        val jpeg = clean.open().use { it.readBytes() }
        ImageSanitizer.requireNoMetadata(jpeg)
        store.replacePhoto(id, jpeg)
        return StrippedCapture(video = false, AttachmentOptions(width = clean.width, height = clean.height))
    }
}
