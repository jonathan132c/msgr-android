package app.msgr.core.camera

import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * A camera JPEG made ready for the capture cache (MSGR-31.3-ANDROID): the camera's own EXIF block is dropped and,
 * when the photo must be turned, a minimal EXIF block holding only the Orientation tag is written after SOI. The
 * capture is taken in memory (no CameraX temp file), so this is where its rotation goes; the review screen and
 * ImageSanitizer both turn a photo upright by that tag. Dropping the camera's block also drops any tag it carried.
 * Every other segment and the entropy-coded data are copied byte for byte. Pure JVM so it tests without a device.
 */
object JpegOrientation {
    private const val MARKER = 0xFF
    private const val SOI = 0xD8
    private const val SOS = 0xDA
    private const val APP1 = 0xE1
    private const val TEM = 0x01
    private const val RST0 = 0xD0
    private const val EOI = 0xD9
    private const val BYTE_MASK = 0xFF
    private const val BITS_PER_BYTE = 8
    private const val QUARTER_TURN = 90
    private const val FULL_TURN = 360

    /** A segment's payload starts after its marker (2 bytes) and its length (2 bytes). */
    private const val PAYLOAD_AT = 4
    private const val EXIF_HEADER_BYTES = 6

    /** The EXIF Orientation value for a clockwise turn of [rotationDegrees]: 1 (none), 6, 3 or 8. */
    fun orientation(rotationDegrees: Int): Int {
        require(rotationDegrees % QUARTER_TURN == 0) { "rotation $rotationDegrees is not a quarter turn" }
        return ORIENTATIONS[Math.floorMod(rotationDegrees, FULL_TURN) / QUARTER_TURN]
    }

    /**
     * [jpeg] with the camera's EXIF block removed and, unless [rotationDegrees] is 0, an Orientation-only block for it.
     * Throws IOException for bytes that are not a JPEG or end inside a header segment.
     */
    fun tagged(
        jpeg: ByteArray,
        rotationDegrees: Int,
    ): ByteArray {
        val orientation = orientation(rotationDegrees)
        if (jpeg.size < 2 || jpeg.u8(0) != MARKER || jpeg.u8(1) != SOI) throw IOException("not a JPEG")
        val out = ByteArrayOutputStream(jpeg.size + EXIF_SEGMENT_BYTES)
        out.write(jpeg, 0, 2)
        if (orientation != 1) out.write(exifSegment(orientation))
        var pos = 2
        while (pos < jpeg.size) pos = copySegment(jpeg, pos, out)
        return out.toByteArray()
    }

    /** Copies the segment at [pos] into [out] unless it is an EXIF block; returns where the next one starts. */
    private fun copySegment(
        jpeg: ByteArray,
        pos: Int,
        out: ByteArrayOutputStream,
    ): Int {
        if (pos + 1 >= jpeg.size || jpeg.u8(pos) != MARKER) throw IOException("JPEG header cut at $pos")
        val marker = jpeg.u8(pos + 1)
        return when {
            // A fill byte before a marker.
            marker == MARKER -> {
                out.write(MARKER)
                pos + 1
            }
            // The scan (and anything without a length) starts the data: the rest is copied as it is.
            marker == SOS || marker == TEM || marker in RST0..EOI -> {
                out.write(jpeg, pos, jpeg.size - pos)
                jpeg.size
            }
            else -> {
                val end = segmentEnd(jpeg, pos)
                if (!(marker == APP1 && jpeg.isExifAt(pos + PAYLOAD_AT))) out.write(jpeg, pos, end - pos)
                end
            }
        }
    }

    /** Where the length-prefixed segment whose marker is at [pos] ends; IOException when it runs past [jpeg]. */
    private fun segmentEnd(
        jpeg: ByteArray,
        pos: Int,
    ): Int {
        if (pos + PAYLOAD_AT > jpeg.size) throw IOException("JPEG segment cut at $pos")
        val length = (jpeg.u8(pos + 2) shl BITS_PER_BYTE) or jpeg.u8(pos + 2 + 1)
        val end = pos + 2 + length
        if (length < 2 || end > jpeg.size) throw IOException("JPEG segment cut at $pos")
        return end
    }

    /** True when the bytes at [at] are "Exif\0\0", the payload start of an EXIF APP1 segment. */
    private fun ByteArray.isExifAt(at: Int): Boolean = at + EXIF_HEADER_BYTES <= size &&
        (0 until EXIF_HEADER_BYTES).all { this[at + it] == EXIF_TEMPLATE[PAYLOAD_AT + it] }

    /** The bytes of an APP1 EXIF segment holding one tag, Orientation = [orientation] (big-endian TIFF, one IFD). */
    internal fun exifSegment(orientation: Int): ByteArray = EXIF_TEMPLATE.copyOf().also {
        it[ORIENTATION_AT] = orientation.toByte()
    }

    /** The size of [exifSegment], marker included. */
    internal const val EXIF_SEGMENT_BYTES = 36

    /** Where [exifSegment]'s Orientation value (the SHORT's low byte) sits. */
    internal const val ORIENTATION_AT = 29

    private val EXIF_TEMPLATE =
        listOf(
            // APP1 marker and length (34: the length field and 32 bytes of payload).
            "FFE10022",
            // "Exif\0\0".
            "457869660000",
            // TIFF header: "MM", 42, IFD0 at offset 8.
            "4D4D002A00000008",
            // IFD0: one entry — tag 0x0112 (Orientation), type 3 (SHORT), count 1, value (set per photo), padding.
            "0001",
            "011200030000000100010000",
            // No next IFD.
            "00000000",
        ).joinToString("").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** EXIF Orientation per clockwise quarter turn: none, 90° (6), 180° (3), 270° (8). */
    private val ORIENTATIONS = intArrayOf(1, 6, 3, 8)

    private fun ByteArray.u8(at: Int): Int = this[at].toInt() and BYTE_MASK
}
