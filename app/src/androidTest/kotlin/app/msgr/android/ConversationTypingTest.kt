package app.msgr.android

import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * The animated typing row (MSGR-3.16-ANDROID) on the stateless conversation screen, seeded like the Conversation
 * artboard (Mara Okafor, typing). Every test holds the composition clock (autoAdvance off — the test environment
 * cancels infinite animations while it auto-advances) and steps it frame by frame, measuring the dots' laid-out
 * bounds. The system animator duration scale — the signal the row reads — is written for real through the shell and
 * restored afterwards, so the device's own animation setting can never decide an outcome.
 */
@RunWith(AndroidJUnit4::class)
class ConversationTypingTest {
    private val compose = createComposeRule()
    private val animatorScale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(animatorScale).around(compose)

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private var peerTyping by mutableStateOf(true)

    private val noActions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    /** The screen at animator duration [scale], typing as [peerTyping] says, on a clock only the test advances. */
    private fun show(scale: String) {
        animatorScale.set(scale)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val state =
                ConversationUiState(
                    title = "Mara Okafor",
                    selfAci = self,
                    timerSeconds = ConversationFixture.WEEK_SECONDS,
                    messages = ConversationFixture.messages("mara", self),
                    peerTyping = peerTyping,
                )
            MsgrTheme { ConversationScreen(state, ComposerState(), noActions, ConversationFormat(ZoneOffset.UTC)) }
        }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun dotBounds(index: Int): DpRect {
        val dot = compose.onNodeWithTag(ConversationTags.typingDot(index), useUnmergedTree = true)
        return dot.getUnclippedBoundsInRoot()
    }

    private val typingText =
        hasText(TYPING) and hasAnyAncestor(hasTestTag(ConversationTags.TYPING_ROW))

    /** Whether any recomposer still has frame work queued: an infinite transition always awaits its next frame. */
    private fun framesPending(): Boolean {
        compose.waitForIdle()
        return Recomposer.runningRecomposers.value.any { it.hasPendingWork }
    }

    @Test
    fun aPeerTypingEventShowsOneDescribedLiveRowWithThreeHiddenDotsAndTheExactText() {
        show(scale = "1")

        compose
            .onNodeWithContentDescription(TYPING)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onAllNodesWithContentDescription(TYPING).assertCountEquals(1)

        val dots =
            compose.onAllNodes(
                SemanticsMatcher("is a typing dot") {
                    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(DOT_TAG_PREFIX) == true
                } and hasAnyAncestor(hasTestTag(ConversationTags.TYPING_ROW)),
                useUnmergedTree = true,
            )
        dots.assertCountEquals(3)
        repeat(3) { index ->
            val config =
                compose
                    .onNodeWithTag(ConversationTags.typingDot(index), useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .config
            // Hidden from TalkBack: the dot carries nothing but the test tag — no description, text, role or action.
            val keys = config.map { it.key.name }
            assertEquals("dot $index semantics", listOf(SemanticsProperties.TestTag.name), keys)
            assertTrue("dot $index does not clear its semantics", config.isClearingSemantics)
        }

        // The visible text is exactly the copy, and it is the only text in the row.
        compose.onNode(typingText, useUnmergedTree = true).assertTextEquals(TYPING)
        compose
            .onAllNodes(hasAnyAncestor(hasTestTag(ConversationTags.TYPING_ROW)) and hasText("", substring = true), true)
            .assertCountEquals(1)
    }

    @Test
    fun theDotsPeakInOrderOneHundredFiftyMsApartAndTheCycleRepeatsEvery1200Ms() {
        show(scale = "1")

        val start = compose.mainClock.currentTime
        val times = mutableListOf<Long>()
        val tops = List(3) { mutableListOf<Dp>() }
        while (compose.mainClock.currentTime - start <= TWO_CYCLES_MS) {
            times += compose.mainClock.currentTime - start
            repeat(3) { tops[it] += dotBounds(it).top }
            compose.mainClock.advanceTimeByFrame()
        }

        val firstCycle = times.indices.filter { times[it] < BOUNCE_MS }
        val peaks =
            (0 until 3).map { dot ->
                val highest = firstCycle.minOf { tops[dot][it] }
                val atPeak = firstCycle.filter { tops[dot][it] == highest }
                // The middle of the frames drawn at the top, so pixel rounding of the eased peak cannot bias one dot.
                (times[atPeak.first()] + times[atPeak.last()]) / 2.0
            }
        assertTrue("peaks out of order: $peaks", peaks[0] < peaks[1] && peaks[1] < peaks[2])
        listOf(peaks[1] - peaks[0], peaks[2] - peaks[1]).forEach { gap ->
            assertTrue("dots peak $gap ms apart, expected 150 (peaks $peaks)", abs(gap - STAGGER_MS) <= FRAME_SLACK_MS)
        }
        repeat(3) { dot ->
            val rise = tops[dot].maxOf { it } - tops[dot].minOf { it }
            assertTrue("dot $dot rose $rise", rise.value in 3f..4.5f)
            // Same time in the next cycle, same place.
            firstCycle.forEach { i ->
                val j = times.indexOf(times[i] + BOUNCE_MS)
                if (j >= 0) {
                    val drift = abs((tops[dot][j] - tops[dot][i]).value)
                    assertTrue("dot $dot at ${times[i]} vs ${times[j]} ms moved $drift dp", drift <= PIXEL_DP)
                }
            }
        }
    }

    @Test
    fun withAnimatorDurationScaleZeroTheTextAndDotsDoNotMoveOverTwoSeconds() {
        show(scale = "0")

        val textBounds = { compose.onNode(typingText, useUnmergedTree = true).getUnclippedBoundsInRoot() }
        val first = List(3) { dotBounds(it) } + textBounds()
        val samples =
            (1..4).map {
                compose.mainClock.advanceTimeBy(STILL_STEP_MS)
                List(3) { dotBounds(it) } + textBounds()
            }
        samples.forEachIndexed { step, sample ->
            assertEquals("bounds after ${(step + 1) * STILL_STEP_MS} ms (dots 0-2, then text)", first, sample)
        }
        assertFalse("an animation is still asking for frames with animations removed", framesPending())
    }

    @Test
    fun theTypingStopEventRemovesTheRowAndLeavesNoAnimationRunning() {
        peerTyping = false
        show(scale = "1")
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertFalse("the screen asks for frames before anyone types, so the probe cannot tell", framesPending())

        compose.runOnUiThread { peerTyping = true }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        repeat(3) { compose.onNodeWithTag(ConversationTags.typingDot(it), useUnmergedTree = true).assertExists() }
        assertTrue("the typing animation is not running while the row shows", framesPending())

        compose.runOnUiThread { peerTyping = false }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.onNodeWithContentDescription(TYPING).assertDoesNotExist()
        compose.onNodeWithTag(ConversationTags.TYPING_ROW, useUnmergedTree = true).assertDoesNotExist()
        assertFalse("an infinite transition outlived the typing row", framesPending())
    }

    /** Writes the global animator duration scale through the shell for one test, then puts the old value back. */
    private class AnimatorScaleRule : ExternalResource() {
        private var previous: String? = null

        fun set(value: String) {
            if (previous == null) previous = shell("settings get global $SETTING")
            shell("settings put global $SETTING $value")
            val now = shell("settings get global $SETTING")
            check(now.toFloat() == value.toFloat()) { "animator duration scale is $now after writing $value" }
        }

        override fun after() {
            val restore = previous ?: return
            if (restore == "null") {
                shell("settings delete global $SETTING")
            } else {
                shell("settings put global $SETTING $restore")
            }
        }

        /** Runs [command] as the shell user and waits for it by reading its output to the end. */
        private fun shell(command: String): String {
            val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
            return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText().trim() }
        }

        private companion object {
            const val SETTING = "animator_duration_scale"
        }
    }

    private companion object {
        const val TYPING = "Mara is typing"
        const val DOT_TAG_PREFIX = "conversation.typingDot."
        const val BOUNCE_MS = 1_200L
        const val TWO_CYCLES_MS = 2 * BOUNCE_MS
        const val STAGGER_MS = 150.0

        /** One 16 ms frame either way: the clock steps in frames, so a peak lands on the nearest one. */
        const val FRAME_SLACK_MS = 16.0

        /** One device pixel at the medium phone's density (2.625), in dp. */
        const val PIXEL_DP = 0.4f
        const val STILL_STEP_MS = 500L
        const val SETTLE_MS = 1_000L
    }
}
