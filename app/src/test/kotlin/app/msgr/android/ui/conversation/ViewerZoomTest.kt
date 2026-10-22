package app.msgr.android.ui.conversation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The image viewer's zoom and pan rules (MSGR-5.8-ANDROID): clamps, double-tap toggle, pan limits, reset. */
class ViewerZoomTest {
    private val viewport = Size(1000f, 2000f)
    private val centre = Offset(500f, 1000f)

    @Test
    fun `a pinch zooms about the fingers and never past the maximum`() {
        val pinched = ViewerZoom.RESET.transformed(viewport, centre, Offset.Zero, zoom = 2f)
        assertEquals(2f, pinched.scale, "scale after a 2x pinch was ${pinched.scale}")
        assertEquals(Offset.Zero, pinched.offset, "a pinch at the centre moved the image to ${pinched.offset}")

        val far = pinched.transformed(viewport, centre, Offset.Zero, zoom = 100f)
        assertEquals(ViewerZoom.MAX_SCALE, far.scale, "scale past the maximum was ${far.scale}")
    }

    @Test
    fun `a pinch never shrinks the image below fitted`() {
        val zoomed = ViewerZoom(scale = 3f, offset = Offset(200f, -300f))
        val shrunk = zoomed.transformed(viewport, centre, Offset.Zero, zoom = 0.01f)
        assertEquals(ViewerZoom.MIN_SCALE, shrunk.scale, "scale below fitted was ${shrunk.scale}")
        assertEquals(Offset.Zero, shrunk.offset, "fitted image left offset ${shrunk.offset}")
        assertTrue(!shrunk.zoomed, "fitted reported zoomed")
    }

    @Test
    fun `the point under an off-centre pinch stays under the fingers`() {
        val focus = Offset(700f, 1200f)
        val pinched = ViewerZoom.RESET.transformed(viewport, focus, Offset.Zero, zoom = 2f)
        // The content point at (focus - centre) / 1 is drawn at offset + 2 * (focus - centre); it must stay at focus.
        val drawn = centre + pinched.offset + (focus - centre) * 2f
        assertEquals(focus, drawn, "the pinched point moved to $drawn")
    }

    @Test
    fun `nothing pans at fitted scale`() {
        val panned = ViewerZoom.RESET.transformed(viewport, centre, Offset(300f, 300f), zoom = 1f)
        assertEquals(ViewerZoom.RESET, panned, "a drag at 1x gave $panned")
    }

    @Test
    fun `a pan while zoomed moves the image and stops at each edge`() {
        val zoomed = ViewerZoom(scale = 2f)
        val small = zoomed.transformed(viewport, centre, Offset(100f, -100f), zoom = 1f)
        assertEquals(Offset(100f, -100f), small.offset, "a small pan gave ${small.offset}")

        // At 2x the image reaches half a viewport past each edge: 500 px across, 1000 px down.
        val limits =
            listOf(
                Offset(10_000f, 0f) to Offset(500f, 0f),
                Offset(-10_000f, 0f) to Offset(-500f, 0f),
                Offset(0f, 10_000f) to Offset(0f, 1000f),
                Offset(0f, -10_000f) to Offset(0f, -1000f),
            )
        limits.forEach { (pan, edge) ->
            val stopped = zoomed.transformed(viewport, centre, pan, zoom = 1f)
            assertEquals(edge, stopped.offset, "a pan of $pan stopped at ${stopped.offset}")
        }
    }

    @Test
    fun `a double tap zooms in from fitted and resets when zoomed`() {
        val tapped = ViewerZoom.RESET.toggled(viewport, centre)
        assertEquals(ViewerZoom.DOUBLE_TAP_SCALE, tapped.scale, "double tap from fitted gave ${tapped.scale}")
        assertTrue(tapped.zoomed, "double-tapped image is not zoomed")

        val reset = tapped.copy(offset = Offset(120f, 80f)).toggled(viewport, Offset(10f, 10f))
        assertEquals(ViewerZoom.RESET, reset, "double tap while zoomed gave $reset")
    }

    @Test
    fun `a double tap near an edge keeps the image covering the viewport`() {
        val tapped = ViewerZoom.RESET.toggled(viewport, Offset(0f, 0f))
        val limit = ViewerZoom.clamp(Offset(10_000f, 10_000f), tapped.scale, viewport)
        assertEquals(limit, tapped.offset, "a corner double tap gave ${tapped.offset}")
    }

    @Test
    fun `accessibility steps zoom in and out about the centre within the limits`() {
        val zoomedIn = ViewerZoom.RESET.stepped(viewport, ViewerZoom.STEP)
        assertEquals(ViewerZoom.STEP, zoomedIn.scale, "zoom in gave ${zoomedIn.scale}")
        val zoomedOut = zoomedIn.stepped(viewport, 1f / ViewerZoom.STEP)
        assertEquals(ViewerZoom.MIN_SCALE, zoomedOut.scale, 1e-4f, "zoom out gave ${zoomedOut.scale}")
        val floor = ViewerZoom.RESET.stepped(viewport, 1f / ViewerZoom.STEP)
        assertEquals(ViewerZoom.RESET, floor, "zoom out at fitted gave $floor")
    }
}
