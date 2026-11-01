package app.msgr.android.attachments

import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.GifSanitizer
import app.msgr.core.content.AttachmentPointer
import java.io.InputStream

/**
 * A picked GIF as it is sent (MSGR-5.14-ANDROID): image/gif whatever its provider labels it, never re-encoded so it
 * stays animated. MSGR-11.68-ANDROID: every read goes through [GifSanitizer], so its comment and XMP/other
 * application blocks never reach the recipient. [size] stays the provider's hint (the stripped GIF is never larger);
 * the uploader records the bytes it actually read.
 */
internal class GifSource private constructor(
    private val picked: AttachmentSource,
) : AttachmentSource {
    override val size: Long get() = picked.size
    override val contentType: String = AttachmentPointer.GIF_CONTENT_TYPE
    override val fileName: String? get() = picked.fileName

    override fun open(): InputStream = GifSanitizer.strip(picked.open())

    override fun toString(): String = "GifSource"

    /** Building the source. */
    companion object {
        /** [picked] as the GIF that is sent. */
        fun of(picked: AttachmentSource): GifSource = GifSource(picked)
    }
}
