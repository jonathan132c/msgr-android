package app.msgr.android.messaging

import androidx.annotation.VisibleForTesting
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.PreviewHttp
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.previews.HostResolver
import app.msgr.core.previews.LinkPreviewFetcher
import app.msgr.core.previews.LinkPreviewGenerator
import app.msgr.core.previews.PreparedThumbnail
import app.msgr.core.previews.PreviewDraft
import app.msgr.core.previews.PreviewFailure
import app.msgr.core.previews.PreviewTransport
import app.msgr.core.previews.ReencodedImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * "Generate preview" on this device (MSGR-5.12-ANDROID): :core's [LinkPreviewGenerator] — the fetch policy, the inert
 * metadata scan — over [PreviewHttp]'s own client, the thumbnail re-encoded by [ImageSanitizer] (pixels only: no EXIF,
 * no GPS) and uploaded through [AttachmentRuntime] like any attachment. Runs on IO and NEVER under the protocol lock: a
 * slow site must not hold up sending or receiving. Logs event names only — never a url, title or description.
 */
class LinkPreviewRuntime internal constructor(
    private val attachments: AttachmentRuntime,
    private val clock: () -> Long,
) {
    /** The preview client, built on first use: its own connection pool, never MsgrHttp's. */
    private val http by lazy { PreviewHttp() }

    /**
     * The preview of [url] as [PreviewDraft.Loaded], or [PreviewDraft.Failed] naming the bound that stopped it. Runs
     * to completion even when the caller is cancelled (at most [LinkPreviewFetcher.DEADLINE_MS]): the blocking fetch
     * cannot be interrupted. Once the caller is cancelled (MSGR-11.182-ANDROID: PreviewController cancels a stale
     * generate) the thumbnail is no longer uploaded, and a result the cancelled caller never receives has its uploaded
     * thumbnail discarded here — whenever the cancellation lands, so no outbox file is orphaned.
     */
    // detekt InjectDispatcher: the fetch, the re-encode and the upload are blocking network and CPU work.
    @Suppress("InjectDispatcher")
    suspend fun generate(url: String): PreviewDraft {
        val caller = currentCoroutineContext()[Job]
        var produced: PreviewDraft? = null
        try {
            return withContext(NonCancellable + Dispatchers.IO) {
                generateNow(url) { caller?.isActive != false }.also { produced = it }
            }
        } catch (cancelled: CancellationException) {
            // withContext drops its result when the caller was cancelled meanwhile: the caller never sees it.
            (produced as? PreviewDraft.Loaded)?.thumbnail?.let(::discard)
            throw cancelled
        }
    }

    /** [wanted] is read just before the thumbnail upload: false skips it, as nobody will receive the preview. */
    private suspend fun generateNow(
        url: String,
        wanted: () -> Boolean,
    ): PreviewDraft {
        val seams = testSeams
        val fetcher =
            LinkPreviewFetcher(
                seams?.transport ?: http,
                seams?.resolver ?: PreviewHttp.SystemResolver,
                clock,
            )
        val generator =
            LinkPreviewGenerator(fetcher, ::reencode) { source, options ->
                // Not uploaded: the generator then leaves the preview imageless, a result nobody receives anyway.
                if (wanted()) {
                    attachments.uploadPreviewImage(source, options)
                } else {
                    AttachmentUploadResult.SourceUnreadable
                }
            }
        val draft = Messaging.guarded("link_preview_failed") { generator.generate(url) }
        if (draft is PreviewDraft.Failed) MsgrLogger.info(TAG, "link_preview_failed_${draft.failure.name}")
        return draft ?: PreviewDraft.Failed(url, PreviewFailure.Network)
    }

    /** A loaded preview that will not be sent: its encrypted upload file goes now (its blob expires on the relay). */
    fun discard(thumbnail: PreparedThumbnail) {
        thumbnail.outboxFile?.let(attachments.store::deleteOutboxFile)
    }

    /** The thumbnail as a metadata-free JPEG, or null when it does not decode as an image. */
    private fun reencode(raw: ByteArray): ReencodedImage? = try {
        val sanitized = ImageSanitizer.sanitize { ByteArrayInputStream(raw) }
        ReencodedImage(sanitized.open().use { it.readBytes() }, sanitized.width, sanitized.height)
    } catch (_: IOException) {
        null
    }

    /** The network seams an instrumented test points at a local server; null in production. */
    @VisibleForTesting
    class TestSeams(
        val transport: PreviewTransport,
        val resolver: HostResolver,
    )

    /** Test hooks. */
    companion object {
        private const val TAG = "msgr.previews"

        /**
         * Test-only: the transport and resolver every generate uses instead of [PreviewHttp] and the system resolver,
         * so a test serves the "linked site" from a local server it records. Never set from main code.
         */
        @VisibleForTesting
        @Volatile
        var testSeams: TestSeams? = null
    }
}
