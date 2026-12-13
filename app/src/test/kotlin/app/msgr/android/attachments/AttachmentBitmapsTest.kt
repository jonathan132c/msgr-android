package app.msgr.android.attachments

import app.msgr.android.profile.AvatarImage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-2.14-ANDROID review: a contact's avatar is the peer's own bytes, so the dimensions it declares are untrusted.
 * The decode's memory bound is the sample size: whatever the declared size, the decoded longest edge stays within
 * [AvatarImage.MAX_EDGE], so a tile never allocates more than about MAX_EDGE squared ARGB pixels.
 */
class AttachmentBitmapsTest {
    @Test
    fun `an image already within the edge decodes at full size`() {
        assertEquals(1, AttachmentBitmaps.sampleSize(512, 300, AvatarImage.MAX_EDGE), "sample of 512x300")
    }

    @Test
    fun `just over the edge halves`() {
        assertEquals(2, AttachmentBitmaps.sampleSize(513, 10, AvatarImage.MAX_EDGE), "sample of 513x10")
    }

    @Test
    fun `a huge declared size is sampled down to within the edge`() {
        listOf(65_535 to 65_535, 40_000 to 1, 1 to 30_000, Int.MAX_VALUE to Int.MAX_VALUE).forEach { (w, h) ->
            val sample = AttachmentBitmaps.sampleSize(w, h, AvatarImage.MAX_EDGE)
            val edge = maxOf(w, h) / sample
            assertTrue(edge <= AvatarImage.MAX_EDGE, "decoded edge of ${w}x$h at sample $sample: $edge")
            assertTrue(edge > AvatarImage.MAX_EDGE / 2, "over-sampled ${w}x$h at sample $sample: $edge")
        }
    }

    @Test
    fun `an HD original over the pixel budget is refused, one at the budget is admitted`() {
        val atBudget = AttachmentBitmaps.pixels(8_192, 4_096)
        val overBudget = AttachmentBitmaps.pixels(8_192, 4_097)
        val fifty = AttachmentBitmaps.pixels(8_160, 6_120)
        val huge = AttachmentBitmaps.pixels(Int.MAX_VALUE, Int.MAX_VALUE)

        assertTrue(ImageSanitizer.fitsOriginal(atBudget), "refused $atBudget px at the budget")
        assertTrue(ImageSanitizer.fitsOriginal(AttachmentBitmaps.pixels(4_032, 3_024)), "refused a 12 MP capture")
        listOf(overBudget, fifty, huge).forEach { px ->
            assertFalse(ImageSanitizer.fitsOriginal(px), "admitted $px px over ${ImageSanitizer.ORIGINAL_MAX_PIXELS}")
        }
        assertTrue(huge > 0, "the pixel count overflowed: $huge")
    }
}
