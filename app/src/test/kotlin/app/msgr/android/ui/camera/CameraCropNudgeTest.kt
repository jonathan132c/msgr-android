package app.msgr.android.ui.camera

import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.NormRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** MSGR-11.259-ANDROID: the Free crop frame's accessibility actions move one edge by one step, inside the image. */
class CameraCropNudgeTest {
    private val step = CameraSendDimens.CROP_NUDGE_FRACTION
    private val min = CameraSendDimens.CROP_MIN_FRACTION
    private val middle = NormRect(0.2f, 0.3f, 0.8f, 0.7f)

    private fun assertRect(
        expected: NormRect,
        actual: NormRect,
        what: String,
    ) {
        val e = listOf(expected.left, expected.top, expected.right, expected.bottom)
        val a = listOf(actual.left, actual.top, actual.right, actual.bottom)
        e.zip(a).forEachIndexed { i, (want, got) -> assertEquals(want, got, TOLERANCE, "$what: edge $i of $actual") }
    }

    @Test
    fun `each edge moves by exactly the delta and the other three stay put`() {
        assertRect(NormRect(0.25f, 0.3f, 0.8f, 0.7f), nudgedEdge(middle, CropEdge.Left, step), "left in")
        assertRect(NormRect(0.15f, 0.3f, 0.8f, 0.7f), nudgedEdge(middle, CropEdge.Left, -step), "left out")
        assertRect(NormRect(0.2f, 0.35f, 0.8f, 0.7f), nudgedEdge(middle, CropEdge.Top, step), "top in (down)")
        assertRect(NormRect(0.2f, 0.25f, 0.8f, 0.7f), nudgedEdge(middle, CropEdge.Top, -step), "top out (up)")
        assertRect(NormRect(0.2f, 0.3f, 0.75f, 0.7f), nudgedEdge(middle, CropEdge.Right, -step), "right in")
        assertRect(NormRect(0.2f, 0.3f, 0.85f, 0.7f), nudgedEdge(middle, CropEdge.Right, step), "right out")
        assertRect(NormRect(0.2f, 0.3f, 0.8f, 0.65f), nudgedEdge(middle, CropEdge.Bottom, -step), "bottom in (up)")
        assertRect(NormRect(0.2f, 0.3f, 0.8f, 0.75f), nudgedEdge(middle, CropEdge.Bottom, step), "bottom out (down)")
    }

    @Test
    fun `an edge stops at the image's border and then cannot move outward`() {
        val nearLeft = NormRect(0.02f, 0.3f, 0.8f, 0.7f)

        assertEquals(0f, nudgedEdge(nearLeft, CropEdge.Left, -step).left, "clamped at 0, not -0.03")
        val atLeft = NormRect(0f, 0.3f, 0.8f, 0.7f)
        assertSame(atLeft, nudgedEdge(atLeft, CropEdge.Left, -step), "already at 0: the same rectangle comes back")
        val atBottom = NormRect(0.2f, 0.3f, 0.8f, 1f)
        assertSame(atBottom, nudgedEdge(atBottom, CropEdge.Bottom, step), "already at 1")
        assertEquals(1f, nudgedEdge(NormRect(0.2f, 0.3f, 0.98f, 0.7f), CropEdge.Right, step).right, "clamped at 1")
    }

    @Test
    fun `an edge stops the minimum fraction short of the opposite one and never inverts the frame`() {
        val narrow = NormRect(0.2f, 0.3f, 0.32f, 0.7f)

        assertEquals(0.32f - min, nudgedEdge(narrow, CropEdge.Left, step).left, TOLERANCE, "left stops at right - min")
        val atMin = NormRect(0.2f, 0.3f, 0.2f + min, 0.7f)
        assertSame(atMin, nudgedEdge(atMin, CropEdge.Left, step), "no room: unchanged")
        assertSame(atMin, nudgedEdge(atMin, CropEdge.Right, -step), "no room from the other side either")
        val short = NormRect(0.2f, 0.3f, 0.8f, 0.3f + min)
        assertSame(short, nudgedEdge(short, CropEdge.Bottom, -step), "the vertical minimum too")
        assertSame(short, nudgedEdge(short, CropEdge.Top, step), "the vertical minimum from the top")
    }

    @Test
    fun `a frame already smaller than the minimum is not pushed outward by a move in`() {
        val tiny = NormRect(0.5f, 0.5f, 0.55f, 0.55f)

        assertSame(tiny, nudgedEdge(tiny, CropEdge.Left, step), "left in")
        assertSame(tiny, nudgedEdge(tiny, CropEdge.Right, -step), "right in")
    }

    private companion object {
        const val TOLERANCE = 1e-4f
    }
}
