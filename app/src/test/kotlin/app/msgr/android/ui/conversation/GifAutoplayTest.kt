package app.msgr.android.ui.conversation

import android.graphics.drawable.Animatable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.68-ANDROID (review nit on MSGR-5.14, GifPainter.kt:74): a remembered GIF started its animation even with
 * the system's "Remove animations" on (animator duration scale 0), which the typing row already honours
 * ([rememberMotionEnabled]). The start call itself is recorded, so "never started" is told apart from "started, then
 * stopped".
 */
class GifAutoplayTest {
    private class Recording : Animatable {
        var starts = 0
        var stops = 0
        private var running = false

        override fun start() {
            starts++
            running = true
        }

        override fun stop() {
            stops++
            running = false
        }

        override fun isRunning(): Boolean = running
    }

    @Test
    fun `with Remove animations on, a GIF is never started and shows its first frame`() {
        val animation = Recording()

        GifAutoplay.begin(animation, motionEnabled = false)

        assertEquals(0, animation.starts, "start() calls with the animator duration scale at 0")
        assertEquals(0, animation.stops, "stop() calls (a start-then-stop would also leave it idle)")
    }

    @Test
    fun `with animations allowed, a GIF starts once`() {
        val animation = Recording()

        GifAutoplay.begin(animation, motionEnabled = true)

        assertEquals(1, animation.starts, "start() calls with animations on")
        assertEquals(true, animation.isRunning(), "running")
    }

    @Test
    fun `a still frame (API 26-27, no animation) is left alone either way`() {
        GifAutoplay.begin(null, motionEnabled = true)
        GifAutoplay.begin(null, motionEnabled = false)
    }
}
