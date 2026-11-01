package app.msgr.android.attachments

/**
 * How a picked file is prepared before it is encrypted and uploaded (MSGR-5.4-ANDROID, MSGR-5.14-ANDROID). Pure, so the
 * rule unit-tests on the JVM without a content provider:
 *
 * - [Gif]: the bytes are a GIF — sent as image/gif, whatever the provider calls it, never re-encoded so it stays
 *   animated; its comment and application-extension blocks (where XMP sits) are dropped by
 *   [app.msgr.core.attachments.GifSanitizer] ([GifSource], MSGR-11.68-ANDROID). The bytes decide, never the label: a
 *   file labelled image/gif that is really a JPEG is re-encoded.
 * - [Sanitize]: any other image (by label or by bytes) is re-encoded so no GPS EXIF survives.
 * - [AsIs]: everything else (videos, documents) is sent as it is.
 */
enum class PrepareRoute {
    Gif,
    Sanitize,
    AsIs,
    ;

    /** Picking the route. */
    companion object {
        /** The route of a file the provider labels [contentType] whose leading bytes are of kind [signature]. */
        fun of(
            contentType: String,
            signature: ImageSignature.Kind,
        ): PrepareRoute = when {
            signature == ImageSignature.Kind.Gif -> Gif
            signature == ImageSignature.Kind.Photo || contentType.startsWith(IMAGE) -> Sanitize
            else -> AsIs
        }

        private const val IMAGE = "image/"
    }
}
