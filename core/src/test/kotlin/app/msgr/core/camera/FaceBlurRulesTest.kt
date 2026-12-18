package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** MSGR-31.9-ANDROID AC1/AC3: how detections and drags become areas, which area a tap means, the blur's strength. */
class FaceBlurRulesTest {
    @Test
    fun `detections are normalized in order and one running past the photo is clamped`() {
        val rects =
            BlurRules.fromDetections(
                listOf(PxRect(100, 50, 300, 250), PxRect(-20, 0, 100, 120), PxRect(900, 700, 1100, 900)),
                srcW = 1000,
                srcH = 800,
            )

        assertEquals(NormRect(0.1f, 0.0625f, 0.3f, 0.3125f), rects[0], "first box: $rects")
        assertEquals(NormRect(0f, 0f, 0.1f, 0.15f), rects[1], "left overshoot clamped: $rects")
        assertEquals(NormRect(0.9f, 0.875f, 1f, 1f), rects[2], "right and bottom overshoot clamped: $rects")
    }

    @Test
    fun `a box nothing of which is inside the photo or that is empty is dropped`() {
        val rects =
            BlurRules.fromDetections(
                listOf(PxRect(1200, 0, 1400, 100), PxRect(50, 50, 50, 90), PxRect(10, 10, 60, 60)),
                srcW = 1000,
                srcH = 800,
            )

        assertEquals(1, rects.size, "only the real box survives: $rects")
        assertEquals(0.01f, rects.single().left, "and it is the third one")
    }

    @Test
    fun `no detection and an empty photo size both answer no areas`() {
        assertEquals(emptyList<NormRect>(), BlurRules.fromDetections(emptyList(), 1000, 800))
        assertEquals(emptyList<NormRect>(), BlurRules.fromDetections(listOf(PxRect(0, 0, 10, 10)), 0, 0))
    }

    @Test
    fun `a drag in any direction is the same normalized area`() {
        val a = NormPoint(0.1f, 0.7f)
        val b = NormPoint(0.3f, 0.9f)

        val forward = BlurRules.fromDrag(a, b)
        val backward = BlurRules.fromDrag(b, a)
        assertEquals(NormRect(0.1f, 0.7f, 0.3f, 0.9f), forward, "forward drag")
        assertEquals(forward, backward, "the same area dragged the other way")
        assertEquals(forward, BlurRules.fromDrag(NormPoint(0.3f, 0.7f), NormPoint(0.1f, 0.9f)), "the other diagonal")
    }

    @Test
    fun `a drag with a side under the minimum is no area and one exactly at it is`() {
        assertNull(BlurRules.fromDrag(NormPoint(0.1f, 0.1f), NormPoint(0.1f, 0.5f)), "zero width")
        val thin = NormPoint(0.5f, 0.1f + BlurRules.MIN_FRACTION / 2)
        assertNull(BlurRules.fromDrag(NormPoint(0.1f, 0.1f), thin), "thin")
        assertNotNull(BlurRules.fromDrag(NormPoint(0.1f, 0.1f), NormPoint(0.5f, 0.5f)), "a real drag")
        val atMin = BlurRules.fromDrag(NormPoint(0.25f, 0.25f), NormPoint(0.25f + BlurRules.MIN_FRACTION, 0.5f))
        assertNotNull(atMin, "a side of exactly the minimum is kept")
    }

    @Test
    fun `a drag past the photo is clamped into it`() {
        val rect = BlurRules.fromDrag(NormPoint(0.8f, 0.8f), NormPoint(1.4f, 1.3f))

        assertEquals(NormRect(0.8f, 0.8f, 1f, 1f), rect, "clamped drag")
    }

    @Test
    fun `a tap on overlapping areas hits the last one added and a tap on none hits nothing`() {
        val edits =
            PhotoEdits.None
                .withBlurs(listOf(NormRect(0.1f, 0.1f, 0.5f, 0.5f)))
                .withBlur(NormRect(0.3f, 0.3f, 0.7f, 0.7f))

        assertEquals(2L, BlurRules.hit(edits, NormPoint(0.4f, 0.4f)), "overlap: the last one drawn")
        assertEquals(1L, BlurRules.hit(edits, NormPoint(0.2f, 0.2f)), "only the first")
        assertEquals(2L, BlurRules.hit(edits, NormPoint(0.6f, 0.6f)), "only the second")
        assertNull(BlurRules.hit(edits, NormPoint(0.9f, 0.9f)), "outside both")
        assertNull(BlurRules.hit(PhotoEdits.None, NormPoint(0.2f, 0.2f)), "no blur at all")
    }

    @Test
    fun `the radius is the strength fraction of the short side with a floor`() {
        assertEquals(40, BlurRules.radiusPx(400, 200), "0.2 of the short side 200")
        assertEquals(40, BlurRules.radiusPx(200, 400), "the same either way round")
        assertEquals(BlurRules.MIN_RADIUS_PX, BlurRules.radiusPx(5, 5), "a tiny area still gets the floor")
    }
}
