package app.msgr.android.ui.camera

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.msgr.android.ui.theme.CameraSendDimens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.9-ANDROID review round 1: the live drag outline's rectangle and the blurred area's 44dp target; round 2: the
 * detection-failed line's place below the top row.
 */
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

    @Test
    fun `the detection-failed line sits below the top row's chips with side margins`() {
        val topRowBottom = CameraSendDimens.topRowTop + CameraSendDimens.toolSize

        assertTrue(
            CameraSendDimens.blurFailedTop > topRowBottom,
            "blurFailedTop = ${CameraSendDimens.blurFailedTop}, the top row ends at $topRowBottom",
        )
        val side = CameraSendDimens.blurFailedSideMargin
        val rowSide = CameraSendDimens.topRowSide
        assertTrue(side >= rowSide, "blurFailedSideMargin = $side, topRowSide = $rowSide")
    }
}
