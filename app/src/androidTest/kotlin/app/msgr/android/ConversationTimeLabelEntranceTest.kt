package app.msgr.android

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.LocalConversationListState
import app.msgr.android.ui.conversation.LocalMessageMotionProbe
import app.msgr.android.ui.conversation.MessageMotionProbe
import app.msgr.android.ui.conversation.MotionFrame
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * MSGR-11.262-ANDROID (nit 1 of MSGR-34.1's review): a day-and-time label and the gap above its message are NOT part of
 * the arriving bubble's entrance. MSGR-21.1's offset, scale and fade used to wrap the whole row, so the label slid,
 * shrank and faded with the bubble. The row's own height still grows from 0 (older rows glide as before); only the
 * bubble moves. Every assertion is MEASURED on the production [ConversationScreen] on a held composition clock: the
 * label's laid-out box mapped through every layer above it, unclipped, against the same label at rest — never the
 * presence of a node. Opacity, which a box cannot show, is read from pixels (the label) and from what the bubble's
 * layer is given through the test-only probe (the bubble).
 */
@RunWith(AndroidJUnit4::class)
class ConversationTimeLabelEntranceTest {
    private val compose = createComposeRule()
    private val animatorScale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(animatorScale).around(compose)

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private var live by mutableStateOf(state(ConversationFixture.messages("mara", self)))
    private var listState: LazyListState? = null
    private var expectedMuted = Color.Unspecified
    private val frames = ConcurrentHashMap<String, MutableList<MotionFrame>>()
    private val probe = MessageMotionProbe { id, frame -> frames.getOrPut(id) { CopyOnWriteArrayList() } += frame }
    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private fun state(messages: List<MessageRow>) = ConversationUiState(
        title = "Mara Okafor",
        selfAci = self,
        timerSeconds = ConversationFixture.WEEK_SECONDS,
        messages = messages,
        clock = { ConversationFixture.at(18, 1) },
    )

    private fun show(scale: String) {
        animatorScale.set(scale)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val list = rememberLazyListState().also { listState = it }
            CompositionLocalProvider(
                LocalConversationListState provides list,
                LocalMessageMotionProbe provides probe,
            ) {
                MsgrTheme {
                    expectedMuted = MsgrColors.muted
                    ConversationScreen(live, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC))
                }
            }
        }
        advance(SETTLE_MS)
    }

    private fun advance(ms: Long) = compose.mainClock.advanceTimeBy(ms)

    /** A labelled arrival at 18:00 UTC, more than 2 h after the fixture's last message (14:06). */
    private fun arrive(outgoing: Boolean) {
        val row =
            MessageRow(
                id = ARRIVAL,
                conversationId = "mara",
                senderAci = if (outgoing) self else ConversationFixture.MARA_ACI,
                sentAt = ConversationFixture.at(18, 0),
                body = "Back after the break",
                status = if (outgoing) MessageStatus.Sending else MessageStatus.Delivered,
            )
        compose.runOnUiThread { live = live.copy(messages = live.messages + row) }
        compose.mainClock.advanceTimeByFrame()
    }

    /** [tag]'s node through every layer above it, in root px, unclipped. */
    private fun shown(tag: String): Rect {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        var rect = Rect.Zero
        compose.runOnUiThread {
            val coordinates = node.layoutInfo.coordinates
            rect = coordinates.findRootCoordinates().localBoundingBoxOf(coordinates, clipBounds = false)
        }
        return rect
    }

    private fun label(): Rect = shown(ConversationTags.timeLabel(ARRIVAL))

    private fun message(): Rect = shown(ConversationTags.message(ARRIVAL))

    /** The arrival item's allocated height (its own growth), not the content's transformed bounds. */
    private fun allocatedHeight(): Int {
        compose.waitForIdle()
        var height: Int? = null
        compose.runOnUiThread {
            height = checkNotNull(listState).layoutInfo.visibleItemsInfo.single { it.key == ARRIVAL }.size
        }
        return checkNotNull(height) { "no measured item height for $ARRIVAL" }
    }

    /**
     * How far the label's top is below the item's top, with the item's top taken as the list's bottom edge less the
     * item's allocated height (the newest row is flush with it). The constant padding of the list cancels against the
     * same measure at rest, so a label that was moved by the entrance's offset differs from rest by that offset.
     */
    private fun labelBelowItemTop(): Float {
        val list = shown(ConversationTags.LIST)
        val label = label()
        compose.waitForIdle()
        var diag = ""
        var below = 0f
        compose.runOnUiThread {
            val info = checkNotNull(listState).layoutInfo
            val item = info.visibleItemsInfo.single { it.key == ARRIVAL }
            // Reversed list: the item's offset runs up from the viewport's bottom edge (after its content padding).
            val itemTop = list.top + info.viewportSize.height - item.offset - item.size
            below = label.top - itemTop
            diag = "list=$list label=$label offset=${item.offset} size=${item.size} viewport=${info.viewportSize}"
        }
        lastDiag = diag
        return below
    }

    private var lastDiag = ""

    private fun px(dp: Float): Float {
        val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
        return dp * metrics.density
    }

    private fun assertNear(
        what: String,
        expected: Float,
        actual: Float,
        tolerance: Float,
    ) = assertTrue("$what was $actual, expected $expected +- $tolerance", abs(expected - actual) <= tolerance)

    /** The label at its own place and size through the entrance: no scale, no slide, whatever the bubble does. */
    private fun assertLabelUntransformed(outgoing: Boolean) {
        show(scale = "1")
        arrive(outgoing)
        val bubbleAtStart = message()
        val labelAtStart = label()
        val offsetAtStart = labelBelowItemTop()
        val diagAtStart = lastDiag
        val heightAtStart = allocatedHeight()
        advance(FRAME_MS * 2)
        val labelInFlight = label()
        val offsetInFlight = labelBelowItemTop()
        val heightInFlight = allocatedHeight()
        advance(ROW_GROW_MS + SLACK_MS)
        val heightGrown = allocatedHeight()
        advance(SETTLE_MS)
        val labelAtRest = label()
        val offsetAtRest = labelBelowItemTop()
        val diagAtRest = lastDiag
        val bubbleAtRest = message()
        val who = if (outgoing) "sent" else "received"

        listOf("t = 0" to labelAtStart, "two frames in" to labelInFlight).forEach { (when_, box) ->
            assertNear("$who label width $when_", labelAtRest.width, box.width, PIXEL)
            assertNear("$who label height $when_", labelAtRest.height, box.height, PIXEL)
            assertNear("$who label centre x $when_", labelAtRest.center.x, box.center.x, PIXEL)
        }
        assertNear("$who label top below its item at t = 0 [$diagAtStart | rest $diagAtRest]", offsetAtRest, offsetAtStart, PIXEL)
        assertNear("$who label top below its item two frames in", offsetAtRest, offsetInFlight, PIXEL)

        // The bubble beside it still runs its entrance, so this is not "nothing animates".
        val ratio = if (outgoing) SEND_SCALE else RECEIVE_SCALE
        assertNear("$who bubble width scale at t = 0", ratio, bubbleAtStart.width / bubbleAtRest.width, RATIO_SLACK)
        assertNotNull("the $who bubble's layer was given no frame", frames[ARRIVAL]?.lastOrNull())

        // The row still grows from 0 to label + gap + bubble, so the rows before it glide rather than jump.
        val full = labelAtRest.height + bubbleAtRest.height + px(TIME_LABEL_CHROME_DP)
        assertNear("$who item allocated height at t = 0", 0f, heightAtStart.toFloat(), PIXEL)
        assertTrue("$who item height $heightInFlight not between 0 and $full", heightInFlight > 0 && heightInFlight < full)
        assertTrue("$who item height $heightGrown after row-grow not the full row (>= $full)", heightGrown >= full - px(1f))
    }

    @Test
    fun aReceivedLabelledRowKeepsItsLabelStillWhileTheBubbleRisesIn() = assertLabelUntransformed(outgoing = false)

    @Test
    fun aSentLabelledRowKeepsItsLabelStillWhileTheBubbleLiftsOut() = assertLabelUntransformed(outgoing = true)

    /** With the animator scale 0 only the bubble fades; the label is at full opacity from its first frame. */
    @Test
    fun withAnimationsRemovedTheLabelIsNotFadedButTheBubbleIs() {
        show(scale = "0")
        arrive(outgoing = false)
        compose.onNodeWithTag(ConversationTags.timeLabel(ARRIVAL), useUnmergedTree = true).assertTextEquals("Today · 18:00")
        val bubbleAlpha = checkNotNull(frames[ARRIVAL]?.lastOrNull()) { "the bubble's layer was given no frame" }.alpha
        assertNear("the arriving bubble's opacity one frame in", 0f, bubbleAlpha, ALPHA_SLACK)

        val image = compose.onNodeWithTag(ConversationTags.timeLabel(ARRIVAL), useUnmergedTree = true).captureToImage()
        val pixels = image.toPixelMap()
        var ink = 0
        for (x in 0 until pixels.width) {
            for (y in 0 until pixels.height) {
                val c = pixels[x, y]
                if (abs(c.red - expectedMuted.red) < INK_SLACK &&
                    abs(c.green - expectedMuted.green) < INK_SLACK &&
                    abs(c.blue - expectedMuted.blue) < INK_SLACK
                ) {
                    ink++
                }
            }
        }
        assertTrue("no muted ink pixel in the label one frame in (alpha $bubbleAlpha): it was faded with the bubble", ink > 0)
    }

    private companion object {
        const val ARRIVAL = "arrival"
        const val FRAME_MS = 16L
        const val ROW_GROW_MS = 280L
        const val SLACK_MS = 2 * FRAME_MS
        const val SETTLE_MS = 1_000L
        const val PIXEL = 1.5f
        const val RATIO_SLACK = 0.02f
        const val ALPHA_SLACK = 0.02f
        const val INK_SLACK = 0.08f
        const val SEND_SCALE = 0.9f
        const val RECEIVE_SCALE = 0.94f

        /** The label's 10 dp padding above it (20 dp gap less the 10 dp list gap) and its 10 dp spacer to the bubble. */
        const val TIME_LABEL_CHROME_DP = 20f
    }
}
