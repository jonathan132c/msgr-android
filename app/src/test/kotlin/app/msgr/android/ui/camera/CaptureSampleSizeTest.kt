package app.msgr.android.ui.camera

import app.msgr.android.attachments.captureSampleSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-31.3-ANDROID: the review decodes a capture at most 2048 px on its long side, by a power-of-two sample. */
class CaptureSampleSizeTest {
    @Test
    fun `an image already within the edge is decoded whole`() {
        assertEquals(1, captureSampleSize(2048, 1536, 2048), "4:3 at the edge")
        assertEquals(1, captureSampleSize(64, 48, 2048), "fixture-sized photo")
    }

    @Test
    fun `a larger image halves until its long side fits, whichever side is long`() {
        assertEquals(2, captureSampleSize(4032, 3024, 2048), "12 MP landscape")
        assertEquals(2, captureSampleSize(3024, 4032, 2048), "12 MP portrait")
        assertEquals(4, captureSampleSize(8192, 6144, 2048), "50 MP")
    }
}
