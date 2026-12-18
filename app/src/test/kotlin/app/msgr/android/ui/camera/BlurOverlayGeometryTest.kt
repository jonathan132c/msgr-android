package app.msgr.android.ui.camera

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-31.9-ANDROID review round 1: the live drag outline's rectangle and the blurred area's 44dp target. */
class BlurOverlayGeometryTest {
    @Test
    fun `a drag up and to the left spans the same rectangle as one down and to the right`() {
        val down = dragRect(Offset(10f, 20f), Offset(110f, 220f))
        val up = dragRect(Offset(110f, 220f), Offset(10f, 20f))

        assertEquals(Rect(10f, 20f, 110f, 220f), up, "the up-left drag's rectangle")
        assertEquals(down, up, "both directions")
        val grown = up.inflate(5f)
        assertEquals(Rect(5f, 15f, 115f, 225f), grown, "inflating grows it outward, never inward")
    }

    @Test
    fun `a small area's target grows to the minimum about its centre and a large axis is kept`() {
        val small = minTargetBounds(Rect(100f, 100f, 120f, 300f), 132f)

        assertEquals(Rect(44f, 100f, 176f, 300f), small, "width grown to 132 about x = 110, height kept")
        val large = Rect(0f, 0f, 200f, 200f)
        assertEquals(large, minTargetBounds(large, 132f), "an area at least the minimum is unchanged")
    }
}
