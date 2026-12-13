package app.msgr.android.messaging

import app.msgr.android.attachments.StrippedCapture
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.log.Logger
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * How a capture's send came out, for the review screen (MSGR-31.22-ANDROID): the [outcome] and whether the photo's
 * edits were [editsCommitted] into the stored capture. Once they were, a retry must send [PhotoEdits.None] — the
 * stored capture already carries the edits, and flattening them again would draw them twice. Meaningful on a failure;
 * an Enqueued send closes the review.
 */
class CaptureSendResult(
    val outcome: CaptureSendOutcome,
    val editsCommitted: Boolean,
)

/**
 * The send's ordered steps for one capture (MSGR-31.22-ANDROID), as plain Kotlin over function seams so the order is
 * asserted by the production class itself. A photo: [read] the stored bytes, [flatten] the edit list into them EXACTLY
 * ONCE, [stripPhoto] (sanitize the flattened bytes, check no metadata survived, then the single replace of the stored
 * capture), then [send] — which encrypts and uploads. Flatten therefore runs before the metadata strip, and the strip
 * before any encryption; a failure before the replace leaves the stored capture byte-identical. A video
 * (MSGR-31.23-ANDROID): the only edit it takes is text. Any other edit (a crop, a turn, a stroke) is refused loudly and
 * nothing is written; text-only edits are [burnVideo]'d into the frames (a Media3 Transformer export that replaces the
 * stored clip), then [stripVideo] (the metadata strip, which runs AFTER the burn so the burn's own container is cleaned
 * too), then [send]. A clip with no edits goes straight to [stripVideo].
 */
// detekt LongParameterList: one seam per step of the send.
@Suppress("LongParameterList")
internal class CaptureSendPipeline(
    private val isVideo: (String) -> Boolean,
    private val read: (String) -> ByteArray,
    private val flatten: (ByteArray, PhotoEdits) -> ByteArray,
    private val stripPhoto: (String, ByteArray) -> StrippedCapture,
    private val burnVideo: (String, PhotoEdits) -> Unit,
    private val stripVideo: (String) -> StrippedCapture,
    private val send: suspend (StrippedCapture) -> CaptureSendOutcome,
    private val logger: Logger,
    /** Set once the stored photo was replaced by its flattened bytes, even if a later step throws. */
    private val committed: AtomicBoolean = AtomicBoolean(false),
) {
    suspend fun run(
        captureId: String,
        edits: PhotoEdits,
    ): CaptureSendResult {
        val stripped =
            try {
                strip(captureId, edits)
            } catch (e: IOException) {
                logger.error(TAG, "capture_strip_failed", e)
                return CaptureSendResult(CaptureSendOutcome.Failed, editsCommitted = committed.get())
            }
        return CaptureSendResult(send(stripped), editsCommitted = committed.get())
    }

    private fun strip(
        captureId: String,
        edits: PhotoEdits,
    ): StrippedCapture {
        if (isVideo(captureId)) {
            // Loudly: a clip with a crop, turn or stroke would otherwise go out without it, as if it were applied.
            if (!edits.isEmpty && !edits.isTextOnly) throw IOException("only text can be burned into a video")
            if (!edits.isEmpty) {
                burnVideo(captureId, edits)
                // The stored clip now carries the text: a retry must send None and burn nothing a second time.
                committed.set(true)
            }
            return stripVideo(captureId)
        }
        val flat = flatten(read(captureId), edits)
        val stripped = stripPhoto(captureId, flat)
        committed.set(true)
        return stripped
    }

    private companion object {
        /** The runtime's own tag: its recording sinks (CameraSendHdFlowTest) read this event under it. */
        const val TAG = "msgr.attachments"
    }
}
