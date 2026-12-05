package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressFrame
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-27.5-ANDROID AC2: with system animations off (the real global animator duration scale at 0, AnimatorScaleRule),
 * pressing a chat list row shows the grown raised shape at once — the FIRST frame the row's press node draws after
 * press-down is already at progress 1 with the row's bounds grown exactly 1dp per side, and no frame between press-down
 * and settle carries an intermediate progress. The paused clock is stepped one frame at a time so every frame drawn is
 * recorded. The control at a scale of 1 must record intermediate frames, so the scale-0 assertion pins the setting,
 * not a recorder that only ever sees settled frames.
 */
@RunWith(AndroidJUnit4::class)
class PressRowMotionTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val animatorScale = AnimatorScaleRule()

    private val recorder = PressRecorder()

    /** Composes three chats, holds the middle row while stepping the clock, and returns the frames it drew. */
    private fun rowFramesAfterPress(): List<PressFrame> {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalPressProbe provides recorder) {
                MsgrTheme(dark = true) {
                    Box(Modifier.fillMaxSize().background(paletteFor(true).background)) {
                        ChatListScreen(ui = chatList(), actions = NoChatListActions, formatter = ChatTimeFormatter())
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
        val row = compose.onNodeWithTag(ChatListTags.row(ROW), useUnmergedTree = true)
        val bounds = row.boundsPx()
        recorder.clear()
        row.pressAndHold()
        // Past the list's tap delay and the spring's settle, under the 400 ms long-press timeout (no row menu).
        compose.stepPressFrames(FRAMES)
        val frames = recorder.inside(bounds, raised = true)
        row.releasePress()
        compose.settlePress()
        return frames
    }

    @Test
    fun withAnimationsOffTheFirstFrameAfterPressDownIsTheGrownRaisedShape() {
        animatorScale.set("0")
        val frames = rowFramesAfterPress()
        assertTrue("scale 0: the row drew no press frame", frames.isNotEmpty())
        val first = frames.first()
        assertEquals("scale 0: the first frame's progress (all: ${frames.map { it.progress }})", 1f, first.progress)
        val px = PressGrowth.GROWTH_DP * compose.density.density
        assertGrownBy("scale 0: the first frame's drawn shape", ownBox(first.boundsInRoot), first.drawn, px)
        val progress = frames.map { it.progress }.distinct()
        assertEquals("scale 0: every frame after press-down is settled, got $progress", listOf(1f), progress)
    }

    @Test
    fun withAnimationsOnTheRowPressSpringsThroughIntermediateFrames() {
        animatorScale.set("1")
        val progress = rowFramesAfterPress().map { it.progress }
        assertTrue("scale 1: no intermediate frame was recorded: $progress", progress.any { it > 0f && it < 1f })
    }

    private fun chatList() = ChatListUi(
        rows = listOf("motion-a", ROW, "motion-c").map { ConversationFixture.conversation(it) },
        folders = emptyList(),
        filter = ChatFilter.All,
        query = "",
    )

    private companion object {
        const val ROW = "motion-b"

        /** 20 frames of 16 ms: the 100 ms tap delay plus the ~200 ms spring, below the 400 ms long press. */
        const val FRAMES = 20
    }
}
