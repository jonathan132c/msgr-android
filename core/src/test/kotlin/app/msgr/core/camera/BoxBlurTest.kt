package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-31.9-ANDROID AC1: the box blur alters a pattern, keeps a flat colour and alpha, and radius 0 is a no-op. */
class BoxBlurTest {
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    private fun checkerboard(
        w: Int,
        h: Int,
    ) = IntArray(w * h) { if ((it % w + it / w) % 2 == 0) black else white }

    @Test
    fun `a checkerboard's interior changes toward grey`() {
        val pixels = checkerboard(24, 24)
        val before = pixels.copyOf()

        BoxBlur.blur(pixels, 24, 24, 3)

        val changed = pixels.indices.count { pixels[it] != before[it] }
        assertTrue(changed >= pixels.size * 9 / 10, "at least 90% changed, was $changed of ${pixels.size}")
        val centre = pixels[12 * 24 + 12] and 0xFF
        assertTrue(centre in 96..160, "the interior is close to mid grey, was $centre")
    }

    @Test
    fun `a flat colour stays exactly flat`() {
        val flat = 0xFF3366CC.toInt()
        val pixels = IntArray(20 * 10) { flat }

        BoxBlur.blur(pixels, 20, 10, 4)

        assertArrayEquals(IntArray(20 * 10) { flat }, pixels, "every pixel keeps its value")
    }

    @Test
    fun `an opaque area stays opaque and a translucent one keeps its alpha`() {
        val opaque = checkerboard(16, 16)
        BoxBlur.blur(opaque, 16, 16, 2)
        assertTrue(opaque.all { (it ushr 24) == 0xFF }, "alpha stays 255 over an opaque area")

        val half = 0x80FF0000.toInt()
        val translucent = IntArray(16 * 16) { half }
        BoxBlur.blur(translucent, 16, 16, 2)
        assertTrue(translucent.all { it == half }, "a flat translucent area is unchanged, alpha included")
    }

    @Test
    fun `radius zero and a negative radius are the identity`() {
        val pixels = checkerboard(8, 8)
        val before = pixels.copyOf()

        BoxBlur.blur(pixels, 8, 8, 0)
        assertArrayEquals(before, pixels, "radius 0")
        BoxBlur.blur(pixels, 8, 8, -3)
        assertArrayEquals(before, pixels, "a negative radius")
    }

    @Test
    fun `a bigger radius blurs a hard edge over a wider band`() {
        fun edge() = IntArray(40) { if (it < 20) black else white }
        val small = edge().also { BoxBlur.blur(it, 40, 1, 2) }
        val big = edge().also { BoxBlur.blur(it, 40, 1, 6) }

        val smallBand = small.count { (it and 0xFF) in 1..254 }
        val bigBand = big.count { (it and 0xFF) in 1..254 }
        assertTrue(bigBand > smallBand, "transition width: radius 2 gave $smallBand, radius 6 gave $bigBand")
        assertNotEquals(edge().toList(), small.toList(), "the edge moved")
    }

    @Test
    fun `an area narrower than the window still blurs without reading outside it`() {
        val pixels = intArrayOf(black, white, black)

        BoxBlur.blur(pixels, 3, 1, 10)

        val distinct = pixels.map { it and 0xFF }.toSet().size
        assertEquals(1, distinct, "a window wider than the line averages it to one value: ${pixels.toList()}")
    }

    @Test
    fun `a pixel array smaller than the size is refused`() {
        assertThrows(IllegalArgumentException::class.java) { BoxBlur.blur(IntArray(3), 2, 2, 1) }
    }
}
