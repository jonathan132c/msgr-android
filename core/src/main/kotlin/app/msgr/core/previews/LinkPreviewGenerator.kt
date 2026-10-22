package app.msgr.core.previews

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.LinkPreview
import java.io.ByteArrayInputStream
import java.io.InputStream

/** A thumbnail after re-encoding: a metadata-free JPEG and its pixel size. */
class ReencodedImage(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
) {
    override fun toString(): String = "ReencodedImage(${width}x$height)"
}

/**
 * The whole "Generate preview" step (MSGR-5.12-ANDROID), pure JVM: [LinkPreviewFetcher] fetches the page and its
 * thumbnail under every bound; [reencode] (:app's ImageSanitizer — pixels only, no EXIF or GPS) turns the thumbnail
 * into a JPEG, or null when it does not decode; [upload] (:core's AttachmentUploader) encrypts and uploads it like any
 * attachment, so the receiver later downloads it from the relay and never from the linked site.
 *
 * A thumbnail that fails at any step leaves a preview without an image; only a page that yields no title and no
 * description (or fails a fetch bound) is a [PreviewDraft.Failed]. Blocking: :app runs it on IO, off the protocol lock.
 */
class LinkPreviewGenerator(
    private val fetcher: LinkPreviewFetcher,
    private val reencode: (ByteArray) -> ReencodedImage?,
    private val upload: (AttachmentSource, AttachmentOptions) -> AttachmentUploadResult,
) {
    /** [url]'s preview as [PreviewDraft.Loaded], or [PreviewDraft.Failed] with the bound that stopped it. */
    fun generate(url: String): PreviewDraft = when (val fetched = fetcher.generate(url)) {
        is LinkPreviewFetcher.Result.Failed -> PreviewDraft.Failed(url, fetched.failure)
        is LinkPreviewFetcher.Result.Fetched -> {
            val thumbnail = fetched.image?.let(::uploadThumbnail)
            val preview =
                LinkPreview(url, fetched.meta.title, fetched.meta.description, thumbnail?.first)
            PreviewDraft.Loaded(url, preview, thumbnail?.second)
        }
    }

    // detekt ReturnCount: an undecodable or oversized image and a failed upload each leave the preview imageless.
    @Suppress("ReturnCount")
    private fun uploadThumbnail(raw: ByteArray): Pair<AttachmentPointer, PreparedThumbnail>? {
        val image = reencode(raw)?.takeIf { it.jpeg.size <= LinkPreview.MAX_IMAGE_BYTES } ?: return null
        val result = upload(JpegSource(image.jpeg), AttachmentOptions(width = image.width, height = image.height))
        val uploaded = result as? AttachmentUploadResult.Uploaded ?: return null
        return uploaded.pointer to PreparedThumbnail(image.jpeg, uploaded.outboxFileName)
    }

    /** The re-encoded thumbnail as an upload source. */
    private class JpegSource(
        private val bytes: ByteArray,
    ) : AttachmentSource {
        override val size: Long get() = bytes.size.toLong()
        override val contentType: String = AttachmentPointer.JPEG_CONTENT_TYPE
        override val fileName: String? = null

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }
}
