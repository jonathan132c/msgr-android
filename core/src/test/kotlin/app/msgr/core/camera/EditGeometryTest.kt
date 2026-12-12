package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/** MSGR-31.22-ANDROID AC1/AC5: what an edit list does to a photo's pixels, over plain numbers. */
class EditGeometryTest {
    private fun assertPoint(
        expected: PxPoint,
        actual: PxPoint,
        message: String,
    ) {
        assertEquals(expected.x, actual.x, 0.01f, "$message: x of $actual")
        assertEquals(expected.y, actual.y, 0.01f, "$message: y of $actual")
    }

    @Test
    fun `square plus one turn is a square image of the shorter edge`() {
        val plan = FlattenPlan.of(4000, 3000, PhotoEdits.None.withCrop(CropRatio.Square).rotated())

        assertEquals(3000, plan.outputW, "output width of $plan")
        assertEquals(3000, plan.outputH, "output height of $plan")
        assertEquals(1, plan.quarterTurns, "turns")
    }

    @Test
    fun `one turn is clockwise the top-left corner goes to the top-right`() {
        val plan = FlattenPlan.of(4000, 3000, PhotoEdits.None.rotated())

        assertEquals(3000, plan.outputW, "rotated width")
        assertEquals(4000, plan.outputH, "rotated height")
        assertPoint(PxPoint(3000f, 0f), plan.toOutput(NormPoint(0f, 0f)), "source top-left")
        assertPoint(PxPoint(3000f, 4000f), plan.toOutput(NormPoint(1f, 0f)), "source top-right")
        assertPoint(PxPoint(0f, 4000f), plan.toOutput(NormPoint(1f, 1f)), "source bottom-right")
        assertPoint(PxPoint(0f, 0f), plan.toOutput(NormPoint(0f, 1f)), "source bottom-left")
    }

    @Test
    fun `a free crop is the exact pixel rectangle`() {
        val edits = PhotoEdits.None.withCrop(CropRatio.Free, NormRect(0.1f, 0.2f, 0.7f, 0.9f))

        val plan = FlattenPlan.of(1000, 800, edits)

        assertEquals(PxRect(100, 160, 700, 720), plan.crop, "crop of $plan")
        assertEquals(600, plan.outputW, "output width")
        assertEquals(560, plan.outputH, "output height")
    }

    private fun turned(
        edits: PhotoEdits,
        turns: Int,
    ): PhotoEdits = (0 until turns).fold(edits) { list, _ -> list.rotated() }

    private fun assertPreset(
        w: Int,
        h: Int,
        turns: Int,
        ratio: CropRatio,
    ) {
        val plan = FlattenPlan.of(w, h, turned(PhotoEdits.None.withCrop(ratio), turns))
        val name = "$ratio on ${w}x$h turned $turns -> ${plan.outputW}x${plan.outputH}"
        if (ratio == CropRatio.Original) {
            assertEquals(PxRect(0, 0, plan.rotatedW, plan.rotatedH), plan.crop, "$name: Original is the whole image")
            return
        }
        val landscape = plan.rotatedW >= plan.rotatedH
        val shapeW = if (landscape) ratio.long else ratio.short
        val shapeH = if (landscape) ratio.short else ratio.long
        val off = abs(plan.outputW.toLong() * shapeH - plan.outputH.toLong() * shapeW)
        assertTrue(off <= maxOf(shapeW, shapeH), "$name: ratio error $off")
        assertTrue(plan.outputW == plan.rotatedW || plan.outputH == plan.rotatedH, "$name: a full side")
        assertEquals((plan.rotatedW - plan.outputW) / 2, plan.crop.left, "$name: centred horizontally")
        assertEquals((plan.rotatedH - plan.outputH) / 2, plan.crop.top, "$name: centred vertically")
    }

    @Test
    fun `every preset on landscape portrait and turned sources has its ratio and is the largest centred rectangle`() {
        val presets = listOf(CropRatio.Original, CropRatio.Square, CropRatio.FourThree, CropRatio.SixteenNine)
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000)) {
            for (turns in 0..1) presets.forEach { assertPreset(w, h, turns, it) }
        }
    }

    @Test
    fun `a portrait photo's four-three is three-four`() {
        val plan = FlattenPlan.of(3000, 4000, PhotoEdits.None.withCrop(CropRatio.FourThree))

        assertEquals(3000, plan.outputW, "width of $plan")
        assertEquals(4000, plan.outputH, "height of $plan")
        val landscape = FlattenPlan.of(4000, 3000, PhotoEdits.None.withCrop(CropRatio.SixteenNine))
        assertEquals(4000, landscape.outputW, "16:9 width")
        assertEquals(2250, landscape.outputH, "16:9 height")
    }

    @Test
    fun `four turns are the unrotated plan and the identity on corners and centre`() {
        val plain = FlattenPlan.of(4000, 3000, PhotoEdits.None)
        val around = FlattenPlan.of(4000, 3000, turned(PhotoEdits.None, 4))
        val corners = listOf(NormPoint(0f, 0f), NormPoint(1f, 0f), NormPoint(1f, 1f), NormPoint(0f, 1f))
        val points = corners + NormPoint(.5f, .5f)

        assertEquals(plain, around, "plan after four turns")
        for (p in points) assertPoint(plain.toOutput(p), around.toOutput(p), "point $p")
    }

    @Test
    fun `a free crop returns to its rectangle after four turns`() {
        val free = NormRect(0.1f, 0.2f, 0.7f, 0.9f)
        val cropped = PhotoEdits.None.withCrop(CropRatio.Free, free)
        val start = FlattenPlan.of(1000, 800, cropped)
        val around = FlattenPlan.of(1000, 800, turned(cropped, 4))

        assertEquals(start.crop, around.crop, "crop after four turns")
    }

    @Test
    fun `toSource is the inverse of toOutput under every turn and a crop`() {
        for (turns in 0..3) {
            val cropped = PhotoEdits.None.withCrop(CropRatio.Free, NormRect(0.1f, 0.2f, 0.9f, 0.8f))
            val edits = turned(cropped, turns)
            val plan = FlattenPlan.of(1600, 900, edits)
            for (p in listOf(NormPoint(0.25f, 0.4f), NormPoint(0.5f, 0.5f), NormPoint(0.8f, 0.6f))) {
                val back = plan.toSource(plan.toOutput(p))
                assertEquals(p.x, back.x, 1e-4f, "x after $turns turns of $p")
                assertEquals(p.y, back.y, 1e-4f, "y after $turns turns of $p")
            }
        }
    }

    @Test
    fun `a crop frame past the image is kept inside it`() {
        val plan = FlattenPlan.of(100, 100, PhotoEdits.None.withCrop(CropRatio.Free, NormRect(0f, 0f, 1f, 1f)))

        assertEquals(PxRect(0, 0, 100, 100), plan.crop, "full free crop")
        assertEquals(NormRect.FULL, plan.cropRect, "its normalized rectangle")
    }
}
