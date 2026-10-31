package app.msgr.android.attachments

/**
 * How a picked file is prepared before it is encrypted and uploaded (MSGR-5.4-ANDROID, MSGR-5.14-ANDROID). Pure, so the
 * rule unit-tests on the JVM without a content provider:
 *
 * - [Gif]: the bytes are a GIF — sent byte for byte as image/gif, whatever the provider calls it, so it stays
 *   animated. The bytes decide, never the label: a file labelled image/gif that is really a JPEG is re-encoded.
 * - [Sanitize]: any other image (by label or by bytes) is re-encoded so no GPS EXIF survives.
 * - [AsIs]: everything else (videos, documents) is sent as it is.
 *
 * Known limit: a GIF's comment or application-extension blocks (where XMP can sit) are sent as they are; a GIF has no
 * EXIF block, so there is no GPS tag to strip.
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
