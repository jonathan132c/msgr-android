package app.msgr.android.ui.chatlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The folder menu card's vertical place (MSGR-3.15-ANDROID review): under the chip when it fits, above it when only
 * that fits, and otherwise inside the screen — never running past the bottom on a short viewport.
 */
class FolderMenuPlacementTest {
    /** A chip pill from y=[chipTop] to 36px below it, a 6px gap and a 20px inset, on a [maxHeight]px screen. */
    private fun placement(
        maxHeight: Int,
        chipTop: Int = 100,
    ) = FolderMenuPlacement(chipTop = chipTop, chipBottom = chipTop + 36, gap = 6, inset = 20, maxHeight = maxHeight)

    @Test
    fun `a card that fits hangs the gap under the chip`() {
        val top = placement(maxHeight = 800).top(height = 200)
        assertEquals(142, top, "top was $top")
    }

    @Test
    fun `a card ending exactly at the bottom inset still hangs under the chip`() {
        val top = placement(maxHeight = 362).top(height = 200)
        assertEquals(142, top, "top was $top")
    }

    @Test
    fun `a card one pixel too tall for below opens the gap above the chip when it fits there`() {
        val top = placement(maxHeight = 600, chipTop = 400).top(height = 139)
        // Below would end at 436 + 6 + 139 = 581, one pixel past 600 - 20; above it starts at 400 - 6 - 139.
        assertEquals(255, top, "top was $top")
    }

    @Test
    fun `on a short screen where neither side fits the card stays inside it`() {
        val maxHeight = 300
        val height = 260
        val top = placement(maxHeight = maxHeight).top(height = height)
        val bottom = top + height
        assertTrue(bottom <= maxHeight - 20, "card $top..$bottom runs past the bottom inset of $maxHeight")
        assertEquals(20, top, "top was $top")
    }

    @Test
    fun `a card taller than the screen starts at the top inset`() {
        val top = placement(maxHeight = 200).top(height = 400)
        assertEquals(20, top, "top was $top")
    }
}
