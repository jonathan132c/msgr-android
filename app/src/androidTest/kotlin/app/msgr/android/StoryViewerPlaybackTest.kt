package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoryViewerPlaybackTest : StoryViewerDeviceTest() {
    @Test
    fun secondStoryHasArtboardTextAndThreeBarsAndAdvancesThenReturnsOnLeftTap() {
        show()
        compose.onNode(hasText("Mara Okafor")).assertExists()
        compose.onNode(hasText("2 h ago · 2 of 3")).assertExists()
        compose.onNode(hasContentDescription(TOMATOES)).assertExists()
        assertDrawn(TOMATOES)
        assertEquals("measured progress bars", 3, bars.get().size)
        // Bracket the 5 s boundary: the probe may report `started` in the frame it is written, so an exact 5,000 ms
        // step can end before the advance's recomposition frame.
        step(4800)
        compose.onNode(hasText("2 h ago · 2 of 3")).assertExists()
        step(300)
        compose.onNode(hasText("2 h ago · 3 of 3")).assertExists()
        assertDrawn("Third")
        stage().performTouchInput { click(Offset(width / 6f, height / 2f)) }
        step(32)
        compose.onNode(hasText("2 h ago · 2 of 3")).assertExists()
        assertDrawn(TOMATOES)
    }

    /** The stage's description replaces the Text node, so the drawn body is read from the Text's own layout. */
    private fun assertDrawn(body: String) {
        compose.runOnIdle { }
        val layout = checkNotNull(textLayout.get()) { "no story text layout recorded" }
        assertEquals("laid-out story text", body, layout.layoutInput.text.text)
        assertTrue("story text size ${layout.size}", layout.size.width > 0 && layout.size.height > 0)
        assertTrue("story text lines ${layout.lineCount}", layout.lineCount > 0)
        assertTrue("story text clipped: ${layout.hasVisualOverflow}", !layout.hasVisualOverflow)
    }

    @Test
    fun aThreeSecondHoldAndManualPausePreserveProgressAndReleaseDoesNotTap() {
        show()
        step(1000)
        stage().performTouchInput { down(center) }
        step(32)
        assertTrue("held signal", frame.get()?.held == true)
        val held = checkNotNull(frame.get())
        step(3000)
        assertEquals("held elapsed progress", held.progress, frame.get()?.progress)
        stage().performTouchInput {
            advanceEventTime(3000)
            up()
        }
        step(32)
        assertEquals("hold release navigated", held.identity, frame.get()?.identity)
        compose.onNode(hasContentDescription("Pause")).performClick()
        step(32)
        compose.onNode(hasContentDescription("Play")).assertExists()
        val paused = frame.get()?.progress
        step(3000)
        assertEquals("manual pause progress", paused, frame.get()?.progress)
        compose.onNode(hasContentDescription("Play")).performClick()
        step(1000)
        assertTrue("resume did not progress", checkNotNull(frame.get()).progress > checkNotNull(paused))
    }

    @Test
    fun realAnimatorScaleZeroIsStaticOverTenSeconds() {
        scale.set("0")
        show()
        step(32)
        val identity = frame.get()?.identity
        step(10_000)
        assertEquals("reduced-motion selection", identity, frame.get()?.identity)
        assertEquals("reduced-motion half fill", 0.5f, frame.get()?.progress)
    }

    @Test
    fun backgroundLifecyclePreservesElapsedPlaybackAndResumesTheRemainingDuration() {
        val owner = StoryViewerLifecycle()
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        show(lifecycle = owner.lifecycle)
        step(1000)
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        step(32)
        val stopped = checkNotNull(frame.get())
        step(10_000)
        assertEquals("background progress", stopped.progress, frame.get()?.progress)
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        step(1000)
        assertEquals("resume counted background time", stopped.identity, frame.get()?.identity)
        assertTrue("resume did not progress", checkNotNull(frame.get()).progress > stopped.progress)
    }
}
