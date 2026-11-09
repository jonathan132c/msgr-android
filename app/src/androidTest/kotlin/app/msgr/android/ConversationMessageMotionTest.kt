package app.msgr.android

import android.os.ParcelFileDescriptor
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.LayoutDirection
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
import app.msgr.android.ui.conversation.TYPING_PROBE_ID
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * Message send and receive motion (MSGR-21.1-ANDROID) on the stateless conversation screen, on a composition clock only
 * the test advances. Position and scale are MEASURED: each row's laid-out box mapped through every layer above it into
 * root pixels, unclipped (LayoutCoordinates.localBoundingBoxOf), compared with the same row at rest. Opacity, which a
 * box cannot show, is what the row's layer is given, recorded through the test-only LocalMessageMotionProbe. "t = 0" is
 * the first frame the new row is composed in; the entrance clock starts on the frame after, so each resting check is
 * taken one frame past the duration. The animator duration scale is written for real through the shell (as
 * ConversationTypingTest does) and restored afterwards.
 */
@RunWith(AndroidJUnit4::class)
class ConversationMessageMotionTest {
    private val compose = createComposeRule()
    private val animatorScale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(animatorScale).around(compose)

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private var live by mutableStateOf(state(emptyList()))
    private var composer by mutableStateOf(ComposerState())
    private var listState: LazyListState? = null

    /** Every frame each row's layer was given, by row id (or TYPING_PROBE_ID). */
    private val frames = ConcurrentHashMap<String, MutableList<MotionFrame>>()
    private val probe = MessageMotionProbe { id, frame -> frames.getOrPut(id) { CopyOnWriteArrayList() } += frame }

    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) {
                composer = composer.copy(text = text)
            }

            // As the route: the row lands and the field clears in the same moment (Composer.kt is unchanged).
            override fun onSend() {
                val outgoing =
                    MessageRow(
                        id = SENT,
                        conversationId = "mara",
                        senderAci = self,
                        sentAt = ConversationFixture.at(12, 30),
                        body = composer.text,
                        status = MessageStatus.Sending,
                    )
                live = live.copy(messages = live.messages + outgoing)
                composer = ComposerState()
            }

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private fun state(messages: List<MessageRow>) = ConversationUiState(
        title = "Mara Okafor",
        selfAci = self,
        timerSeconds = ConversationFixture.WEEK_SECONDS,
        messages = messages,
    )

    /** [count] text rows from Mara, ids "[prefix]0".."[prefix]N". */
    private fun page(
        prefix: String,
        count: Int,
        startHour: Int = 10,
    ): List<MessageRow> = List(count) { i ->
        MessageRow(
            id = "$prefix$i",
            conversationId = "mara",
            senderAci = ConversationFixture.MARA_ACI,
            sentAt = ConversationFixture.at(startHour, 0) + i * 60_000L,
            body = "$prefix message $i",
            status = MessageStatus.Delivered,
        )
    }

    private fun received(id: String) = page(id, 1, startHour = 12).single().copy(id = id, body = "Received $id")

    /**
     * The screen over [live] at animator duration [scale], at the bottom of [messages], on a clock only the test
     * advances (held before the first composition, as ConversationTypingTest does, so the typing row's infinite
     * transition is never cancelled by auto-advancing), then settled for [SETTLE_MS].
     */
    private fun show(
        scale: String,
        messages: List<MessageRow>,
        peerTyping: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) {
        animatorScale.set(scale)
        live = state(messages).copy(peerTyping = peerTyping)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val list = rememberLazyListState().also { listState = it }
            CompositionLocalProvider(
                LocalConversationListState provides list,
                LocalMessageMotionProbe provides probe,
                LocalLayoutDirection provides direction,
            ) {
                MsgrTheme { ConversationScreen(live, composer, actions, ConversationFormat(ZoneOffset.UTC)) }
            }
        }
        advance(SETTLE_MS)
    }

    private fun frame() = compose.mainClock.advanceTimeByFrame()

    private fun advance(ms: Long) = compose.mainClock.advanceTimeBy(ms)

    private fun latest(id: String): MotionFrame? = frames[id]?.lastOrNull()

    /** Message [id]'s row box through every layer above it, in root px, unclipped. */
    private fun shown(id: String): Rect {
        val node = compose.onNodeWithTag(ConversationTags.message(id)).fetchSemanticsNode()
        var rect = Rect.Zero
        compose.runOnUiThread {
            val coordinates = node.layoutInfo.coordinates
            rect = coordinates.findRootCoordinates().localBoundingBoxOf(coordinates, clipBounds = false)
        }
        return rect
    }

    /** Message [id]'s untransformed laid-out size in px. */
    private fun laidOutWidth(id: String): Int {
        val node = compose.onNodeWithTag(ConversationTags.message(id)).fetchSemanticsNode()
        return node.size.width
    }

    /** The LazyColumn item's actual allocated height, separate from the transformed content bounds. */
    private fun allocatedHeight(id: String): Int {
        compose.waitForIdle()
        var height: Int? = null
        compose.runOnUiThread {
            height = checkNotNull(listState).layoutInfo.visibleItemsInfo.single { it.key == id }.size
        }
        return checkNotNull(height) { "no measured item height for $id" }
    }

    private fun contentHeight(id: String): Int = compose
        .onNodeWithTag(ConversationTags.message(id))
        .fetchSemanticsNode()
        .size
        .height

    private fun dp(value: Float): Float {
        val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
        return value * metrics.density
    }

    private fun assertSameRect(
        expected: Rect,
        actual: Rect,
        label: String,
    ) {
        val edges =
            listOf(
                expected.left to actual.left,
                expected.top to actual.top,
                expected.right to actual.right,
                expected.bottom to actual.bottom,
            )
        assertTrue("$label: $actual is not the resting $expected", edges.all { (a, b) -> abs(a - b) <= PIXEL })
    }

    private fun assertNear(
        expected: Float,
        actual: Float,
        tolerance: Float,
        label: String,
    ) = assertTrue("$label was $actual, expected $expected ± $tolerance", abs(expected - actual) <= tolerance)

    private fun composerText(): String {
        val field = compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).fetchSemanticsNode()
        return field.config[SemanticsProperties.EditableText].text
    }

    private fun pillText(): String? = compose
        .onAllNodesWithTag(ConversationTags.NEW_MESSAGES)
        .fetchSemanticsNodes()
        .singleOrNull()
        ?.config
        ?.getOrElse(SemanticsProperties.Text) { emptyList() }
        ?.joinToString("") { it.text }

    /** Sends "On my way" through the real Send button, the clock held; returns once the new row is composed (t = 0). */
    private fun sendThroughTheComposer() {
        compose.runOnUiThread { composer = composer.copy(text = "On my way") }
        frame()
        compose.onNodeWithContentDescription("Send").performClick()
        frame()
        assertEquals("the sent row landed", SENT, live.messages.last().id)
    }

    /** AC2: lift out of the composer; then a received message rising in from below. */
    @Test
    fun aSendLiftsOutOfTheComposerAndAReceivedMessageRisesInFromBelow() {
        show(scale = "1", messages = ConversationFixture.messages("mara", self))

        sendThroughTheComposer()
        assertEquals("composer field at t = 0", "", composerText())
        val sendStart = shown(SENT)
        val sendStartLayer = latest(SENT)
        advance(MOTION_SEND_MS + START_SLACK_MS)
        val sendAt380 = shown(SENT)
        val sendAt380Layer = latest(SENT)
        advance(SETTLE_MS)
        val sendRest = shown(SENT)

        // Measured first: the drawn box against the same row at rest.
        assertNear(0.9f, sendStart.width / sendRest.width, RATIO_SLACK, "sent width scale at t = 0")
        assertNear(0.82f, sendStart.height / sendRest.height, RATIO_SLACK, "sent height scale at t = 0")
        assertNear(sendRest.right - dp(56f), sendStart.right, dp(2f), "sent right edge at t = 0 (56dp toward the start)")
        assertTrue("sent bottom ${sendStart.bottom} not 74dp below rest ${sendRest.bottom}", sendStart.bottom >= sendRest.bottom + dp(70f))
        assertSameRect(sendRest, sendAt380, "sent bubble at t = 380 ms")
        val sendStartFrame = checkNotNull(sendStartLayer) { "the sent row's layer was given no entrance frame at t = 0" }
        val sendAt380Frame = checkNotNull(sendAt380Layer)
        assertNear(0.9f, sendStartFrame.alpha, 0.01f, "sent opacity at t = 0")
        assertNear(0f, sendStartFrame.fill, 0.01f, "sent fill progress at t = 0 (the field's look)")
        assertNear(1f, sendAt380Frame.alpha, 0.001f, "sent opacity at t = 380 ms")
        assertNear(1f, sendAt380Frame.fill, 0.001f, "sent fill at t = 380 ms")

        compose.runOnUiThread { live = live.copy(messages = live.messages + received("in0")) }
        frame()
        val receiveStart = shown("in0")
        val receiveStartLayer = latest("in0")
        advance(MOTION_RECEIVE_MS + START_SLACK_MS)
        val receiveAt340 = shown("in0")
        val receiveAt340Layer = latest("in0")
        advance(SETTLE_MS)
        val receiveRest = shown("in0")

        assertTrue("received top ${receiveStart.top} not below rest ${receiveRest.top}", receiveStart.top >= receiveRest.top + dp(90f))
        assertNear(0.94f, receiveStart.width / receiveRest.width, RATIO_SLACK, "received scale at t = 0")
        assertNear(receiveRest.left, receiveStart.left, dp(1f), "received left edge (bottom-leading origin)")
        assertSameRect(receiveRest, receiveAt340, "received bubble at t = 340 ms")
        val receiveStartFrame = checkNotNull(receiveStartLayer) { "the received row's layer was given no entrance frame" }
        assertNear(0f, receiveStartFrame.alpha, 0.001f, "received opacity at t = 0")
        assertNear(1f, checkNotNull(receiveAt340Layer).alpha, 0.001f, "received opacity at t = 340 ms")
    }

    @Test
    fun rtlSendMirrorsItsOffsetAndBottomTrailingPivot() {
        show(scale = "1", messages = ConversationFixture.messages("mara", self), direction = LayoutDirection.Rtl)
        sendThroughTheComposer()
        val start = shown(SENT)
        val startHeight = allocatedHeight(SENT)
        advance(FRAME_MS * 2)
        val middle = shown(SENT)
        val middleFrame = checkNotNull(latest(SENT))
        val middleHeight = allocatedHeight(SENT)
        advance(ROW_GROW_MS)
        val grownHeight = allocatedHeight(SENT)
        advance(MOTION_SEND_MS - ROW_GROW_MS)
        val at380 = shown(SENT)
        advance(SETTLE_MS)
        val rest = shown(SENT)

        assertNear(rest.left + dp(56f), start.left, PIXEL, "RTL send starts 56dp toward the leading edge")
        assertNear(0.9f, start.width / rest.width, RATIO_SLACK, "RTL send width scale")
        assertNear(0.82f, start.height / rest.height, RATIO_SLACK, "RTL send height scale")
        assertTrue("RTL send must rise from below: $start / $rest", start.bottom >= rest.bottom + dp(70f))
        assertNear(rest.left - dp(middleFrame.offsetXDp), middle.left, PIXEL, "RTL send bottom-left pivot in flight")
        assertNear(middleFrame.scaleX, middle.width / rest.width, RATIO_SLACK, "RTL send intermediate scale")
        assertSameRect(rest, at380, "RTL send at 380ms")
        assertGrowth(SENT, startHeight, middleHeight, grownHeight)
    }

    @Test
    fun rtlReceiveUsesTheBottomLeadingPivot() {
        show(scale = "1", messages = ConversationFixture.messages("mara", self), direction = LayoutDirection.Rtl)
        compose.runOnUiThread { live = live.copy(messages = live.messages + received("in0")) }
        frame()
        val start = shown("in0")
        val startHeight = allocatedHeight("in0")
        advance(FRAME_MS * 2)
        val middle = shown("in0")
        val middleFrame = checkNotNull(latest("in0"))
        val middleHeight = allocatedHeight("in0")
        advance(ROW_GROW_MS)
        val grownHeight = allocatedHeight("in0")
        advance(MOTION_RECEIVE_MS - ROW_GROW_MS)
        val at340 = shown("in0")
        advance(SETTLE_MS)
        val rest = shown("in0")

        assertNear(rest.right, start.right, PIXEL, "RTL receive bottom-right pivot at start")
        assertNear(rest.right, middle.right, PIXEL, "RTL receive bottom-right pivot in flight")
        assertNear(0.94f, start.width / rest.width, RATIO_SLACK, "RTL receive initial scale")
        assertNear(middleFrame.scaleX, middle.width / rest.width, RATIO_SLACK, "RTL receive intermediate scale")
        assertTrue("RTL receive must rise from below: $start / $rest", start.top >= rest.top + dp(90f))
        assertSameRect(rest, at340, "RTL receive at 340ms")
        assertGrowth("in0", startHeight, middleHeight, grownHeight)
    }

    @Test
    fun ltrRowsGrowTheirAllocatedHeightToTheirMeasuredContentHeight() {
        show(scale = "1", messages = ConversationFixture.messages("mara", self))
        sendThroughTheComposer()
        assertMeasuredGrowth(SENT)
        compose.runOnUiThread { live = live.copy(messages = live.messages + received("in0")) }
        frame()
        assertMeasuredGrowth("in0")
    }

    private fun assertMeasuredGrowth(id: String) {
        val start = allocatedHeight(id)
        advance(FRAME_MS * 2)
        val middle = allocatedHeight(id)
        advance(ROW_GROW_MS + START_SLACK_MS)
        val grown = allocatedHeight(id)
        advance(SETTLE_MS)
        assertGrowth(id, start, middle, grown)
    }

    private fun assertGrowth(
        id: String,
        start: Int,
        middle: Int,
        grown: Int,
    ) {
        val full = contentHeight(id).toFloat()
        assertNear(0f, start.toFloat(), PIXEL, "$id initial allocated height")
        assertTrue("$id intermediate allocated height $middle / $full", middle > start && middle < full)
        assertNear(full, grown.toFloat(), PIXEL, "$id allocated height after 280ms")
        assertNear(full, allocatedHeight(id).toFloat(), PIXEL, "$id settled allocated height")
    }

    /** AC3: a peer's message while their typing row shows: the row fades out by 140 ms, the bubble starts after. */
    @Test
    fun theTypingRowFadesOutBeforeThePeersBubbleEnters() {
        show(scale = "1", messages = ConversationFixture.messages("mara", self), peerTyping = true)

        compose.runOnUiThread { live = live.copy(peerTyping = false, messages = live.messages + received("in0")) }
        frame()
        compose.onNodeWithTag(ConversationTags.TYPING_ROW, useUnmergedTree = true).assertExists()
        // Frame by frame from t = 0: the typing row's last fade-out frame and the bubble's frame, side by side.
        val start = compose.mainClock.currentTime
        val timeline = mutableListOf<Triple<Long, MotionFrame?, MotionFrame?>>()
        while (compose.mainClock.currentTime - start <= MOTION_TYPING_OUT_MS + MOTION_RECEIVE_MS + START_SLACK_MS) {
            timeline += Triple(compose.mainClock.currentTime - start, latest(TYPING_PROBE_ID), latest("in0"))
            frame()
        }
        val faded = timeline.indexOfFirst { (_, typing, _) -> typing != null && typing.alpha <= 0.001f }
        val entering = timeline.indexOfFirst { (_, _, bubble) -> bubble != null && bubble.alpha > 0.001f }
        assertTrue("the typing row never reached opacity 0: ${timeline.map { it.second?.alpha }}", faded >= 0)
        val fadedAt = timeline[faded].first
        assertTrue("typing row at opacity 0 only at $fadedAt ms", fadedAt <= MOTION_TYPING_OUT_MS + START_SLACK_MS)
        assertNear(-6f, checkNotNull(timeline[faded].second).offsetYDp, 0.01f, "typing row lift once faded")
        assertTrue("the bubble never entered: ${timeline.map { it.third?.alpha }}", entering >= 0)
        assertTrue("the bubble entered at ${timeline[entering].first} ms, before the typing row was gone ($fadedAt ms)", entering >= faded)
        val early = timeline.take(faded).mapNotNull { it.third }
        assertTrue("the bubble moved before the typing row was gone: $early", early.all { it.offsetYDp >= 95.9f })

        advance(SETTLE_MS)
        compose.onNodeWithTag(ConversationTags.TYPING_ROW, useUnmergedTree = true).assertDoesNotExist()
        assertNear(1f, checkNotNull(latest("in0")).alpha, 0.001f, "received opacity once settled")
    }

    /** AC3: received while scrolled up — no motion, the place held, the pill counting; a send still scrolls and moves. */
    @Test
    fun scrolledUpAReceivedMessageEntersStillAndASendStillScrollsWithItsMotion() {
        show(scale = "1", messages = page("m", 60))
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText(ANCHOR_TEXT))
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val first = firstVisible()

        compose.runOnUiThread { live = live.copy(messages = live.messages + received("in0")) }
        // The new row lies below the viewport; wherever it is composed its drawn box must be its laid-out one.
        val samples =
            sampleEvery(SAMPLE_STEP_MS, until = MOTION_SEND_MS + SETTLE_MS) {
                val composed = compose.onAllNodesWithTag(ConversationTags.message("in0")).fetchSemanticsNodes()
                firstVisible() to composed.firstOrNull()?.let { shown("in0") to it.size.width }
            }
        val held = first.copy(index = first.index + 1, total = first.total + 1)
        samples.forEachIndexed { i, (visible, drawn) ->
            assertEquals("first visible item at sample $i after a received arrival", held, visible)
            drawn?.let { (rect, width) -> assertNear(width.toFloat(), rect.width, PIXEL, "arrival's drawn width at $i") }
        }
        assertEquals("entrance frames given to a row the pill counts", null, frames["in0"])
        assertEquals("pill after one arrival", "1 new message", pillText())

        compose.runOnUiThread { live = live.copy(messages = live.messages + received("in1")) }
        advance(SETTLE_MS)
        assertEquals("pill after two arrivals", "2 new messages", pillText())
        assertEquals("entrance frames given to the second counted row", null, frames["in1"])

        sendThroughTheComposer()
        // The list scrolls down to the new row first; its entrance starts when it is first drawn.
        var waited = 0L
        while (latest(SENT) == null && waited < SCROLL_SETTLE_MS) {
            frame()
            waited += FRAME_MS
        }
        val start = checkNotNull(latest(SENT)) { "a send from far up played no send motion within $waited ms" }
        assertNear(-56f, start.offsetXDp, 0.5f, "sent offset x at t = 0 from far up")
        assertNear(74f, start.offsetYDp, 0.5f, "sent offset y at t = 0 from far up")
        advance(SCROLL_SETTLE_MS)
        val landed = firstVisible()
        assertEquals("after sending from far up: at the bottom (index, offset)", 0 to 0, landed.index to landed.offset)
        assertEquals("after sending from far up: newest row first", SENT, landed.key)
        assertNear(1f, checkNotNull(latest(SENT)).alpha, 0.001f, "sent opacity once settled")
    }

    /** AC3: opening a conversation and an older page loading move no row and show no pill. */
    @Test
    fun openingAndAnOlderPageShowNoEntranceAndNoPill() {
        animatorScale.set("1")
        live = state(page("m", 30))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            var loaded by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { loaded = true }
            val shown = if (loaded) live else live.copy(messages = emptyList())
            CompositionLocalProvider(LocalMessageMotionProbe provides probe) {
                MsgrTheme { ConversationScreen(shown, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
            }
        }
        sampleEvery(SAMPLE_STEP_MS, until = MOTION_SEND_MS + SETTLE_MS) { Unit }
        compose.onNode(hasTestTag(ConversationTags.message("m29"))).assertExists()
        assertEquals("entrance frames on open", emptyMap<String, Any>(), frames.toMap())
        assertEquals("pill on open", null, pillText())

        compose.runOnUiThread { live = live.copy(messages = page("o", 20, startHour = 8) + live.messages) }
        sampleEvery(SAMPLE_STEP_MS, until = MOTION_SEND_MS + SETTLE_MS) { Unit }
        assertEquals("entrance frames after an older page", emptyMap<String, Any>(), frames.toMap())
        assertEquals("pill after an older page", null, pillText())
    }

    /** AC4: with the animator duration scale at 0, each new bubble only fades in over 150 ms; nothing else moves. */
    @Test
    fun withAnimationsRemovedEachNewBubbleOnlyFadesInOver150Ms() {
        show(scale = "0", messages = ConversationFixture.messages("mara", self))

        sendThroughTheComposer()
        assertReducedFade(SENT)

        compose.runOnUiThread { live = live.copy(messages = live.messages + received("in0")) }
        frame()
        assertReducedFade("in0")
    }

    @Test
    fun rtlReducedMotionKeepsFullMeasuredHeightThroughoutTheFade() {
        show(scale = "0", messages = ConversationFixture.messages("mara", self), direction = LayoutDirection.Rtl)
        sendThroughTheComposer()
        assertReducedFade(SENT)
        compose.runOnUiThread { live = live.copy(messages = live.messages + received("in0")) }
        frame()
        assertReducedFade("in0")
    }

    /** Samples [id] at t = 0, 75 and 150 ms (+ the start frame): opacity 0 -> between -> 1, at rest every time. */
    private fun assertReducedFade(id: String) {
        val opacities = mutableListOf<Float>()
        listOf(0L, REDUCED_HALF_MS, REDUCED_HALF_MS + START_SLACK_MS).forEach { step ->
            advance(step)
            val sample = checkNotNull(latest(id)) { "$id was given no fade frame" }
            opacities += sample.alpha
            val label = "$id under animator scale 0 at sample ${opacities.size}"
            assertNear(0f, abs(sample.offsetXDp) + abs(sample.offsetYDp), 0.001f, "$label: offset")
            assertNear(1f, sample.scaleX * sample.scaleY, 0.001f, "$label: layer scale")
            assertNear(1f, sample.height, 0.001f, "$label: row height")
            assertNear(laidOutWidth(id).toFloat(), shown(id).width, PIXEL, "$label: drawn width (scale)")
            assertNear(contentHeight(id).toFloat(), allocatedHeight(id).toFloat(), PIXEL, "$label: measured full height")
        }
        assertNear(0f, opacities[0], 0.001f, "$id opacity at t = 0")
        assertTrue("$id opacity at t = 75 ms was ${opacities[1]}", opacities[1] > 0f && opacities[1] < 1f)
        assertNear(1f, opacities[2], 0.001f, "$id opacity at t = 150 ms")
    }

    /** Runs [sample] at every [step] ms from now until [until] ms later, held clock, returning each result. */
    private fun <T> sampleEvery(
        step: Long,
        until: Long,
        sample: () -> T,
    ): List<T> {
        val results = mutableListOf<T>()
        var elapsed = 0L
        frame()
        while (elapsed <= until) {
            results += sample()
            advance(step)
            elapsed += step
        }
        return results
    }

    private data class FirstVisible(
        val key: Any?,
        val index: Int,
        val offset: Int,
        val total: Int,
    )

    private fun firstVisible(): FirstVisible {
        val list = checkNotNull(listState) { "show did not provide the list state" }
        var result: FirstVisible? = null
        compose.runOnUiThread {
            result =
                FirstVisible(
                    key = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }?.key,
                    index = list.firstVisibleItemIndex,
                    offset = list.firstVisibleItemScrollOffset,
                    total = list.layoutInfo.totalItemsCount,
                )
        }
        return checkNotNull(result)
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
            if (restore == "null") shell("settings delete global $SETTING") else shell("settings put global $SETTING $restore")
        }

        private fun shell(command: String): String {
            val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
            return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText().trim() }
        }

        private companion object {
            const val SETTING = "animator_duration_scale"
        }
    }

    private companion object {
        const val SENT = "sent"
        const val ANCHOR_TEXT = "m message 5"
        const val MOTION_SEND_MS = 380L
        const val MOTION_RECEIVE_MS = 340L
        const val ROW_GROW_MS = 280L
        const val MOTION_TYPING_OUT_MS = 140L
        const val REDUCED_HALF_MS = 75L

        /** One 16 ms frame. */
        const val FRAME_MS = 16L

        /**
         * How far past a duration each "at rest" sample is taken: the entrance clock starts on the frame after the row
         * is first composed (one frame), and frames fall on 16 ms steps, so the end lands within one more.
         */
        const val START_SLACK_MS = 2 * FRAME_MS
        const val SETTLE_MS = 1_000L
        const val SCROLL_SETTLE_MS = 3_000L
        const val SAMPLE_STEP_MS = 50L
        const val RATIO_SLACK = 0.02f
        const val PIXEL = 1.5f
    }
}
