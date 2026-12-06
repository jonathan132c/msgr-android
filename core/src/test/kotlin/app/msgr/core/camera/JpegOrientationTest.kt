package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException

/**
 * MSGR-31.3-ANDROID: the in-memory capture's JPEG goes into the encrypted cache with the camera's EXIF block dropped
 * and its rotation written as an Orientation-only block, every other byte unchanged.
 */
class JpegOrientationTest {
    private val soi = bytes("FFD8")

    // The camera's own EXIF block, carrying a tag that must not survive (a stand-in for location or maker data).
    private val cameraExif = bytes("FFE1000C" + "457869660000" + "DEADBEEF")
    private val jfif = bytes("FFE00010" + "4A46494600010100000100010000")
    private val quant = bytes("FFDB0006" + "00010203")

    // Scan header, entropy-coded data containing a stuffed FF00 and a restart marker, then EOI.
    private val scan = bytes("FFDA0008" + "010100003F00" + "12FF0034FFD05678" + "FFD9")

    @Test
    fun `a turned photo loses the camera's EXIF block and gains an Orientation-only one after SOI`() {
        val jpeg = soi + cameraExif + jfif + quant + scan

        val tagged = JpegOrientation.tagged(jpeg, rotationDegrees = 90)

        val expected = soi + JpegOrientation.exifSegment(6) + jfif + quant + scan
        assertArrayEquals(expected, tagged, "tagged bytes: ${hex(tagged)}")
        assertEquals(6, tagged[2 + JpegOrientation.ORIENTATION_AT].toInt(), "orientation byte")
        assertEquals(-1, hex(tagged).indexOf("DEADBEEF"), "the camera's EXIF payload is gone")
    }

    @Test
    fun `an upright photo gets no EXIF block at all`() {
        val tagged = JpegOrientation.tagged(soi + cameraExif + quant + scan, rotationDegrees = 0)

        assertArrayEquals(soi + quant + scan, tagged, "tagged bytes: ${hex(tagged)}")
    }

    @Test
    fun `quarter turns map to EXIF orientations, negative and full turns included`() {
        assertEquals(1, JpegOrientation.orientation(0), "0")
        assertEquals(6, JpegOrientation.orientation(90), "90")
        assertEquals(3, JpegOrientation.orientation(180), "180")
        assertEquals(8, JpegOrientation.orientation(270), "270")
        assertEquals(8, JpegOrientation.orientation(-90), "-90")
        assertEquals(1, JpegOrientation.orientation(360), "360")
        assertThrows<IllegalArgumentException> { JpegOrientation.orientation(45) }
    }

    @Test
    fun `the Orientation-only block is a well-formed 36-byte APP1 segment`() {
        val segment = JpegOrientation.exifSegment(3)

        assertEquals(JpegOrientation.EXIF_SEGMENT_BYTES, segment.size, "segment size")
        val expected = "FFE10022457869660000" + "4D4D002A00000008" + "0001" + "011200030000000100030000" + "00000000"
        assertEquals(expected, hex(segment), "segment bytes")
    }

    @Test
    fun `bytes that are not a JPEG or end inside a header are refused`() {
        assertThrows<IOException> { JpegOrientation.tagged(bytes("89504E47"), rotationDegrees = 0) }
        assertThrows<IOException> { JpegOrientation.tagged(soi + bytes("FFDB00"), rotationDegrees = 0) }
        assertThrows<IOException> { JpegOrientation.tagged(soi + bytes("FFDB0010" + "0001"), rotationDegrees = 90) }
        assertThrows<IOException> { JpegOrientation.tagged(soi + bytes("00"), rotationDegrees = 0) }
    }

    private fun bytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02X".format(it) }
}
