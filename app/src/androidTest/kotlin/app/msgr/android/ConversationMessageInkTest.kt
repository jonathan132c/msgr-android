package app.msgr.android

import android.os.ParcelFileDescriptor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.EntranceClock
import app.msgr.android.ui.conversation.EntranceKind
import app.msgr.android.ui.conversation.LocalMessageEntrance
import app.msgr.android.ui.conversation.LocalMessageMotionProbe
import app.msgr.android.ui.conversation.MessageItem
import app.msgr.android.ui.conversation.MessageMotion
import app.msgr.android.ui.conversation.MessageMotionProbe
import app.msgr.android.ui.conversation.MotionFrame
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.content.Quote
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
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * MSGR-11.105-ANDROID: inspect production Text layouts, link annotations and decoration pixels. The isolated
 * MessageItem uses the real EntranceClock without the list's clipping/opacity layer, so even t=0 is visible and
 * measurable. The integration cases separately prove ConversationScreen supplies that clock to linked, quoted text.
 */
@RunWith(AndroidJUnit4::class)
class ConversationMessageInkTest {
    private val compose = createComposeRule()
    private val animatorScale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(animatorScale).around(compose)

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val format = ConversationFormat(ZoneOffset.UTC)
    private var direction by mutableStateOf(LayoutDirection.Ltr)
    private var outgoing by mutableStateOf(true)
    private var entrance by mutableStateOf<EntranceClock?>(null)
    private var live by mutableStateOf(state(emptyList()))
    private val latest = AtomicReference<MotionFrame?>()
    private val probe = MessageMotionProbe { id, frame -> if (id == ID) latest.set(frame) }
    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private fun message() = MessageRow(
        id = ID,
        conversationId = "mara",
        senderAci = if (outgoing) self else ConversationFixture.MARA_ACI,
        sentAt = ConversationFixture.at(14, 10),
        body = BODY,
        status = MessageStatus.Read,
        quote = Quote(ConversationFixture.at(14, 0), ConversationFixture.MARA_ACI, EXCERPT),
    )

    private fun state(messages: List<MessageRow>) = ConversationUiState(
        title = AUTHOR,
        selfAci = self,
        messages = messages,
    )

    private fun newClock(
        kind: EntranceKind = EntranceKind.Send,
        reduced: Boolean = false,
    ) = EntranceClock(
        kind,
        0L,
        when {
            reduced -> MessageMotion.reducedFadeMs
            kind == EntranceKind.Send -> MessageMotion.sendMs
            else -> MessageMotion.receiveMs
        },
        reduced,
    ).also {
        it.drawn = true
        it.tick(0L)
    }

    private fun showFixture(clock: EntranceClock?) {
        entrance = clock
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalMessageEntrance provides entrance) {
                MsgrTheme {
                    Box(Modifier.fillMaxSize().background(devicePalette().background).testTag(FIXTURE).padding(INSET_DP.dp)) {
                        MessageItem(message(), state(listOf(message())), format, actions)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** Advance the production clock to an exact elapsed sample, then await its recomposition and layout. */
    private fun at(
        clock: EntranceClock,
        elapsedMs: Long,
    ) {
        compose.runOnUiThread { clock.tick(elapsedMs) }
        redraw()
        assertEquals("elapsed sample", elapsedMs, clock.elapsedMs)
    }

    private fun redraw() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun textNode(text: String): SemanticsNodeInteraction = compose.onNode(
        hasText(text) and hasAnyAncestor(hasTestTag(ConversationTags.message(ID))),
        useUnmergedTree = true,
    )

    private fun textLayout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = textNode(text).fetchSemanticsNode()
        compose.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
        assertEquals("one production layout for '$text'", 1, layouts.size)
        return layouts.single()
    }

    private fun assertBodyAndLinks(
        ink: Color,
        linkInk: Color = ink,
    ) {
        val layout = textLayout(BODY)
        assertColor(ink, layout.layoutInput.style.color, "body ink")
        val annotated = layout.layoutInput.text
        assertEquals("raw message body", BODY, annotated.text)
        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals("one web link", 1, links.size)
        val range = links.single()
        val link = range.item as LinkAnnotation.Url
        assertEquals("link destination", URL, link.url)
        assertEquals("link start", BODY.indexOf(URL), range.start)
        assertEquals("link end", BODY.indexOf(URL) + URL.length, range.end)
        assertEquals("link underline", TextDecoration.Underline, link.styles?.style?.textDecoration)
        assertColor(linkInk, checkNotNull(link.styles?.style?.color), "link ink")
    }

    private fun assertMetadata(ink: Color) {
        val meta = if (outgoing) format.outgoingMeta(message()) else format.incomingMeta(message())
        assertColor(ink, textLayout(meta).layoutInput.style.color, "metadata ink")
    }

    private fun assertQuoteText(ink: Color) {
        assertColor(ink, textLayout(AUTHOR).layoutInput.style.color, "quote author ink")
        assertColor(ink, textLayout(EXCERPT).layoutInput.style.color, "quote excerpt ink")
    }

    /** Parent layout bounds, in root px. Quote text -> its padded Column -> quote Row. */
    private fun parentBounds(
        text: String,
        levels: Int,
    ): Rect {
        val node = textNode(text).fetchSemanticsNode()
        var bounds = Rect.Zero
        compose.runOnUiThread {
            var coordinates = node.layoutInfo.coordinates
            repeat(levels) { coordinates = checkNotNull(coordinates.parentLayoutCoordinates) }
            bounds = coordinates.findRootCoordinates().localBoundingBoxOf(coordinates, clipBounds = false)
        }
        assertTrue("measured parent of '$text': $bounds", bounds.width > 0f && bounds.height > 0f)
        return bounds
    }

    /**
     * A sent bubble's fill at [progress] (MSGR-27.11-ANDROID): the accent fade, each stop lerped from the surface, at
     * the sampled point's place in the measured bubble, mirrored in RTL.
     */
    private fun sentFill(progress: Float): (Offset) -> Color = { point ->
        val bubble =
            compose.onNodeWithTag(ConversationTags.bubble(ID), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val inside = point - bubble.topLeft
        Color(
            fadeArgb(
                devicePalette(),
                bubble.width.toInt(),
                bubble.height.toInt(),
                inside.x.toInt(),
                inside.y.toInt(),
                rtl = direction == LayoutDirection.Rtl,
                progress = progress,
            ),
        )
    }

    /** A received bubble's fill (MSGR-27.18-ANDROID): the neutral fade at the sampled point, mirrored in RTL. */
    private fun receivedFill(): (Offset) -> Color = { point ->
        val bubble =
            compose.onNodeWithTag(ConversationTags.bubble(ID), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val inside = point - bubble.topLeft
        Color(
            neutralFadeArgb(
                devicePalette(),
                bubble.width.toInt(),
                bubble.height.toInt(),
                inside.x.toInt(),
                inside.y.toInt(),
                rtl = direction == LayoutDirection.Rtl,
            ),
        )
    }

    /**
     * Sample flat interiors away from glyphs and rounded corners, using measured production layout bounds; [fill] maps
     * a root-coordinate point to the bubble colour expected there.
     */
    private fun assertDecoration(
        fill: (Offset) -> Color,
        rule: Color,
        quoteFill: Color,
    ) {
        val quote = parentBounds(EXCERPT, levels = 2)
        val fixture = compose.onNodeWithTag(FIXTURE)
        val origin = fixture.fetchSemanticsNode().boundsInRoot.topLeft
        val pixels = fixture.captureToImage().toPixelMap()
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val ruleInset = MsgrDimens.quoteRule.value * density / 2f
        val ruleX = if (direction == LayoutDirection.Rtl) quote.right - ruleInset else quote.left + ruleInset
        val rulePoint = Offset(ruleX, quote.center.y) - origin
        val quotePoint = Offset(quote.center.x, quote.top + FLAT_INSET_DP * density) - origin
        val bubblePadding = if (outgoing) MsgrDimens.outgoingBubblePadding else MsgrDimens.incomingBubbleVertical
        val fillPoint = Offset(quote.center.x, quote.top - bubblePadding.value * density / 2f) - origin
        val fillPixel = pixels[fillPoint.x.toInt(), fillPoint.y.toInt()]
        assertColor(fill(fillPoint + origin), fillPixel, "bubble fill pixel at $fillPoint")
        assertColor(rule, pixels[rulePoint.x.toInt(), rulePoint.y.toInt()], "quote rule pixel at $rulePoint")
        assertColor(
            quoteFill.compositeOver(fill(quotePoint + origin)),
            pixels[quotePoint.x.toInt(), quotePoint.y.toInt()],
            "quote background over bubble pixel at $quotePoint",
        )
    }

    private fun assertPalette(progress: Float) {
        val ink = if (outgoing) lerp(devicePalette().text, devicePalette().onAccent, progress) else devicePalette().text
        assertBodyAndLinks(ink, if (outgoing) ink else devicePalette().accent)
        assertMetadata(if (outgoing) lerp(devicePalette().muted, devicePalette().onAccentMuted, progress) else devicePalette().muted)
        assertQuoteText(ink)
        assertDecoration(
            if (outgoing) sentFill(progress) else receivedFill(),
            if (outgoing) lerp(devicePalette().accent, devicePalette().onAccent, progress) else devicePalette().accent,
            if (outgoing) lerp(devicePalette().quoteOnSurface, devicePalette().quoteOnAccent, progress) else devicePalette().quoteOnSurface,
        )
    }

    @Test
    fun outgoingLinksFollowBodyInkThroughoutSend() {
        val clock = newClock()
        showFixture(clock)
        SAMPLES_MS.forEach { ms ->
            at(clock, ms)
            assertBodyAndLinks(lerp(devicePalette().text, devicePalette().onAccent, MessageMotion.send(ms).fill))
        }
    }

    @Test
    fun outgoingMetadataTracksTheSendFill() {
        val clock = newClock()
        showFixture(clock)
        SAMPLES_MS.forEach { ms ->
            at(clock, ms)
            assertMetadata(lerp(devicePalette().muted, devicePalette().onAccentMuted, MessageMotion.send(ms).fill))
        }
    }

    @Test
    fun outgoingQuoteTextTracksTheSendFill() {
        val clock = newClock()
        showFixture(clock)
        SAMPLES_MS.forEach { ms ->
            at(clock, ms)
            assertQuoteText(lerp(devicePalette().text, devicePalette().onAccent, MessageMotion.send(ms).fill))
        }
    }

    @Test
    fun outgoingQuoteDecorationTracksTheSendFill() {
        val clock = newClock()
        showFixture(clock)
        SAMPLES_MS.forEach { ms ->
            at(clock, ms)
            val progress = MessageMotion.send(ms).fill
            assertDecoration(
                sentFill(progress),
                lerp(devicePalette().accent, devicePalette().onAccent, progress),
                lerp(devicePalette().quoteOnSurface, devicePalette().quoteOnAccent, progress),
            )
        }
    }

    @Test
    fun incomingAndSettledMessageColoursRemainUnchanged() {
        showFixture(null)
        LayoutDirection.entries.forEach { layoutDirection ->
            compose.runOnUiThread { direction = layoutDirection }
            listOf(false, true).forEach { sent ->
                compose.runOnUiThread { outgoing = sent }
                redraw()
                assertPalette(1f)
                val kind = if (sent) EntranceKind.Send else EntranceKind.Receive
                val duration = if (sent) MessageMotion.sendMs else MessageMotion.receiveMs
                val completed = newClock(kind)
                completed.tick(duration)
                completed.tick(duration + FRAME_MS)
                assertTrue("completed entrance", completed.done)
                compose.runOnUiThread { entrance = completed }
                redraw()
                assertPalette(1f)
                compose.runOnUiThread { entrance = null }
            }
            val receive = newClock(EntranceKind.Receive)
            compose.runOnUiThread {
                outgoing = false
                entrance = receive
            }
            listOf(0L, FRAME_MS, MessageMotion.receiveMs).forEach { ms ->
                at(receive, ms)
                assertPalette(1f)
            }
            compose.runOnUiThread { entrance = null }
        }
    }

    @Test
    fun reducedMotionKeepsFinalColoursThroughoutItsFade() {
        animatorScale.set("0")
        val clock = newClock(reduced = true)
        showFixture(clock)
        LayoutDirection.entries.forEach { layoutDirection ->
            compose.runOnUiThread { direction = layoutDirection }
            listOf(false, true).forEach { sent ->
                val kind = if (sent) EntranceKind.Send else EntranceKind.Receive
                val fade = newClock(kind, reduced = true)
                compose.runOnUiThread {
                    outgoing = sent
                    entrance = fade
                }
                listOf(0L, REDUCED_HALF_MS, MessageMotion.reducedFadeMs).forEach { ms ->
                    at(fade, ms)
                    assertPalette(1f)
                }
            }
        }
    }

    private fun showScreen(scale: String) {
        animatorScale.set(scale)
        live = state(listOf(message().copy(id = "old", body = "Older message", quote = null)))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalMessageMotionProbe provides probe) {
                MsgrTheme { ConversationScreen(live, ComposerState(), actions, format) }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { live = live.copy(messages = live.messages + message()) }
        redraw()
    }

    /** Bounded held-clock wait for a frame actually applied by the production row, with its layout completed. */
    private fun awaitFrame(predicate: (MotionFrame) -> Boolean): MotionFrame {
        repeat(MAX_FRAMES) {
            val frame = latest.get()
            if (frame != null && predicate(frame)) return frame
            redraw()
        }
        error("No matching production entrance frame in $MAX_FRAMES frames; last=${latest.get()}")
    }

    @Test
    fun conversationScreenSuppliesSendFillToLinkedQuotedContent() {
        showScreen("1")
        val frame = awaitFrame {
            it.fill > 0f && it.fill < 1f && it.height > 0f && textNode(BODY).fetchSemanticsNode().boundsInRoot.height > 0f
        }
        assertTrue("visible intermediate content", textNode(BODY).fetchSemanticsNode().boundsInRoot.height > 0f)
        val ink = lerp(devicePalette().text, devicePalette().onAccent, frame.fill)
        assertBodyAndLinks(ink)
        assertMetadata(lerp(devicePalette().muted, devicePalette().onAccentMuted, frame.fill))
        assertQuoteText(ink)
    }

    @Test
    fun conversationScreenReducedMotionUsesFinalInkFromItsFirstFrame() {
        direction = LayoutDirection.Rtl
        showScreen("0")
        awaitFrame { it.alpha == 0f }
        assertBodyAndLinks(devicePalette().onAccent)
        assertMetadata(devicePalette().onAccentMuted)
        assertQuoteText(devicePalette().onAccent)
        awaitFrame { it.alpha > 0f && it.alpha < 1f }
        assertBodyAndLinks(devicePalette().onAccent)
        assertMetadata(devicePalette().onAccentMuted)
        assertQuoteText(devicePalette().onAccent)
    }

    private fun assertColor(
        expected: Color,
        actual: Color,
        label: String,
    ) {
        val wanted = expected.toArgb()
        val found = actual.toArgb()
        val channels = listOf(ALPHA_SHIFT, RED_SHIFT, GREEN_SHIFT, 0)
        assertTrue(
            "$label: actual=${found.toUInt().toString(16)}, expected=${wanted.toUInt().toString(16)}",
            channels.all { shift ->
                abs(((wanted ushr shift) and CHANNEL_MASK) - ((found ushr shift) and CHANNEL_MASK)) <= CHANNEL_SLACK
            },
        )
    }

    /** Restore the device's real animator duration scale even when a rendering assertion fails. */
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
        const val ID = "ink"
        const val AUTHOR = "Mara Okafor"
        const val URL = "https://example.test/path?q=1#f"
        const val BODY = "See $URL."
        const val EXCERPT = "A quoted message"
        const val FIXTURE = "message.ink.fixture"
        const val INSET_DP = 32
        const val FLAT_INSET_DP = 3f
        const val FRAME_MS = 16L
        const val REDUCED_HALF_MS = 75L
        const val MAX_FRAMES = 60
        const val ALPHA_SHIFT = 24
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8
        const val CHANNEL_MASK = 0xff
        const val CHANNEL_SLACK = 4
        val SAMPLES_MS = listOf(0L, 16L, 209L, 380L)
    }
}
