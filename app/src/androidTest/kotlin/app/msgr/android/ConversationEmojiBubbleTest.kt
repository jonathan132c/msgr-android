package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageItem
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * MSGR-5.21-ANDROID over the production [MessageItem]: a message of one or two emoji, sent or received, draws them at
 * twice the regular text size (the layout's font size AND its measured box against the same text laid out at
 * [MsgrTypography.body] on this device) with no bubble fill pixel behind them, and keeps its meta line and the failed
 * send's retry; three or more emoji, or emoji mixed with text, keep the regular size inside the filled bubble.
 */
@RunWith(AndroidJUnit4::class)
class ConversationEmojiBubbleTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val format = ConversationFormat(ZoneOffset.UTC)
    private val retries = AtomicInteger()
    private var row by mutableStateOf(message(ONE, outgoing = true))
    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) {
                retries.incrementAndGet()
            }
        }

    private fun message(
        body: String,
        outgoing: Boolean,
        status: MessageStatus = MessageStatus.Delivered,
    ) = MessageRow(
        id = ID,
        conversationId = "mara",
        senderAci = if (outgoing) self else ConversationFixture.MARA_ACI,
        sentAt = ConversationFixture.at(14, 10),
        body = body,
        status = status,
    )

    private fun outgoing(): Boolean = row.senderAci == self

    private fun show() {
        compose.setContent {
            MsgrTheme {
                val fixture = Modifier.fillMaxSize().background(devicePalette().background).testTag(FIXTURE)
                Column(fixture.padding(INSET_DP.dp)) {
                    val state = ConversationUiState(title = "Mara Okafor", selfAci = self, messages = listOf(row))
                    MessageItem(row, state, format, actions)
                    // The same body at the regular message size, the reference the large size is measured against.
                    Text(text = row.body.orEmpty(), style = MsgrTypography.body, modifier = Modifier.testTag(REFERENCE))
                    // MSGR-11.197: the padded body's emoji as the large layout should draw them, at the regular size.
                    Text(PADDED_DRAWN, style = MsgrTypography.body, modifier = Modifier.testTag(PADDED_REFERENCE))
                }
            }
        }
        compose.waitForIdle()
    }

    private fun showRow(next: MessageRow) {
        compose.runOnUiThread { row = next }
        compose.waitForIdle()
    }

    /** The message's body Text, found by its text inside the message row (not by tag, so it exists either way). */
    private fun body(): SemanticsNodeInteraction = compose.onNode(
        hasText(row.body.orEmpty()) and hasAnyAncestor(hasTestTag(ConversationTags.message(ID))),
        useUnmergedTree = true,
    )

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val semantics = node.fetchSemanticsNode()
        compose.runOnIdle { semantics.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
        assertEquals("one layout", 1, layouts.size)
        return layouts.single()
    }

    private fun bubbleBounds(): Rect = compose.onNodeWithTag(ConversationTags.bubble(ID)).fetchSemanticsNode().boundsInRoot

    /** The pixels a bubble fill would cover: just inside the bubble's leading and trailing edges, mid-height. */
    private fun edgePixels(): List<Color> {
        val fixture = compose.onNodeWithTag(FIXTURE)
        val origin = fixture.fetchSemanticsNode().boundsInRoot.topLeft
        val pixels = fixture.captureToImage().toPixelMap()
        val bubble = bubbleBounds()
        val y = (bubble.center.y - origin.y).toInt()
        return listOf(bubble.left + EDGE_PX, bubble.right - EDGE_PX).map { x -> pixels[(x - origin.x).toInt(), y] }
    }

    /**
     * The bubble fill expected at [edgePixels]' two samples: the recv fade for an incoming bubble
     * (MSGR-27.14-ANDROID), the accent fade for a sent one (MSGR-27.11-ANDROID), each at the sample's place in the bubble.
     */
    private fun expectedFills(): List<Color> {
        val bubble = bubbleBounds()
        val width = bubble.width.roundToInt()
        val height = bubble.height.roundToInt()
        val y = (bubble.height / 2).toInt()
        val outgoing = outgoing()
        return listOf(EDGE_PX.toFloat(), bubble.width - EDGE_PX).map { x ->
            val argb =
                if (outgoing) {
                    fadeArgb(devicePalette(), width, height, x.toInt(), y)
                } else {
                    recvFadeArgb(devicePalette(), width, height, x.toInt(), y)
                }
            Color(argb)
        }
    }

    private fun assertLarge(label: String) {
        val layout = layoutOf(body())
        assertEquals("$label: body font size", 30.sp, layout.layoutInput.style.fontSize)
        val reference = layoutOf(compose.onNodeWithTag(REFERENCE, useUnmergedTree = true))
        assertEquals("$label: reference font size", 15.sp, reference.layoutInput.style.fontSize)
        val (large, regular) = layout.size to reference.size
        assertTrue(
            "$label: measured ${large.width}x${large.height}px is not twice ${regular.width}x${regular.height}px",
            abs(large.width - 2 * regular.width) <= SIZE_SLACK_PX &&
                abs(large.height - 2 * regular.height) <= SIZE_SLACK_PX,
        )
        val background = devicePalette().background.toArgb()
        // A fill stop may sit within the fade tolerance of the background (MSGR-27.18's light neutral1 did), so only a
        // sample whose expected fill is told apart from the background can show a fill is absent; at least one always is.
        val telling =
            edgePixels().zip(expectedFills()).count { (pixel, fill) ->
                assertColor(devicePalette().background, pixel, "$label: pixel behind the emoji (no bubble fill)")
                val distinct = !nearColor(fill.toArgb(), background)
                if (distinct) assertTrue("$label: bubble fill pixel present", !nearColor(fill.toArgb(), pixel.toArgb()))
                distinct
            }
        assertTrue("$label: no edge sample tells the bubble fill from the background", telling > 0)
        compose.onNodeWithTag(ConversationTags.emojiBody(ID), useUnmergedTree = true).assertIsDisplayed()
        assertMeta(label)
    }

    private fun assertRegular(label: String) {
        val layout = layoutOf(body())
        assertEquals("$label: body font size", 15.sp, layout.layoutInput.style.fontSize)
        edgePixels().zip(expectedFills()) { pixel, fill ->
            assertTrue(
                "$label: bubble fill pixel ${hex(pixel.toArgb())} is not ${hex(fill.toArgb())}",
                nearColor(fill.toArgb(), pixel.toArgb()),
            )
        }
        val large = compose.onAllNodes(hasTestTag(ConversationTags.emojiBody(ID)), useUnmergedTree = true)
        assertEquals("$label: no large emoji body", 0, large.fetchSemanticsNodes().size)
        assertMeta(label)
    }

    /** The time and delivery state stay visible inside the bubble's bounds. */
    private fun assertMeta(label: String) {
        val meta = if (outgoing()) format.outgoingMeta(row) else format.incomingMeta(row)
        val node = compose.onNode(
            hasText(meta) and hasAnyAncestor(hasTestTag(ConversationTags.bubble(ID))),
            useUnmergedTree = true,
        )
        node.assertIsDisplayed()
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val bubble = bubbleBounds()
        assertTrue("$label: meta '$meta' $bounds inside $bubble", bubble.contains(bounds.center) && bounds.height > 0f)
    }

    @Test
    fun oneOrTwoEmojiRenderAtTwiceTheSizeWithNoBubble() {
        show()
        for (sent in listOf(true, false)) {
            for (body in listOf(ONE, TWO, FAMILY)) {
                showRow(message(body, sent))
                assertLarge("${if (sent) "sent" else "received"} '$body'")
            }
        }
    }

    @Test
    fun threeEmojiOrMixedTextKeepTheRegularBubble() {
        show()
        for (sent in listOf(true, false)) {
            for (body in listOf(THREE, MIXED, "$ONE a")) {
                showRow(message(body, sent))
                assertRegular("${if (sent) "sent" else "received"} '$body'")
            }
        }
    }

    @Test
    fun aFailedLargeEmojiStillShowsNotSentAndRetriesOnTap() {
        row = message(ONE, outgoing = true, status = MessageStatus.Failed)
        show()
        assertLarge("failed")
        compose.onNode(hasText(ConversationFormat.NOT_SENT), useUnmergedTree = true).assertIsDisplayed()
        body().performClick()
        compose.waitForIdle()
        assertEquals("retries after a tap on the failed emoji", 1, retries.get())
    }

    /**
     * MSGR-11.197-ANDROID: with no bubble fill, the meta line (and a failed send's "Not sent · tap to retry") sits on
     * its own surface2 pill, so a chat background photo (MSGR-29.1) never shows straight behind the muted ink. The
     * pixel probed is just outside the meta text's leading edge, inside the pill's horizontal padding.
     */
    @Test
    fun theMetaLineAndNotSentSitOnTheirOwnSurface() {
        show()
        val rows =
            listOf(true, false).flatMap { sent -> listOf(ONE, TWO).map { body -> message(body, sent) } } +
                message(ONE, outgoing = true, status = MessageStatus.Failed)
        for (next in rows) {
            showRow(next)
            val meta = if (outgoing()) format.outgoingMeta(row) else format.incomingMeta(row)
            val label = "${if (outgoing()) "sent" else "received"} '${row.body}' ${row.status}"
            val bounds = compose.onNode(
                hasText(meta) and hasAnyAncestor(hasTestTag(ConversationTags.bubble(ID))),
                useUnmergedTree = true,
            ).fetchSemanticsNode().boundsInRoot
            val fixture = compose.onNodeWithTag(FIXTURE)
            val origin = fixture.fetchSemanticsNode().boundsInRoot.topLeft
            val pixel = fixture.captureToImage().toPixelMap()[
                (bounds.left - EDGE_PX - origin.x).toInt(),
                (bounds.center.y - origin.y).toInt(),
            ]
            assertColor(devicePalette().surface2, pixel, "$label: pixel beside the meta text (its pill)")
            assertTrue("$label: meta drawn straight on the background", !sameColor(devicePalette().background, pixel))
        }
    }

    /**
     * MSGR-11.197-ANDROID: whitespace around and between large emoji (which EmojiMessages skips when counting) is not
     * drawn at 30sp — the body is one line, measured twice the same emoji laid out at [MsgrTypography.body].
     */
    @Test
    fun aWhitespacePaddedEmojiBodyDrawsOnOneLine() {
        row = message(PADDED, outgoing = true)
        show()
        val layout = layoutOf(compose.onNodeWithTag(ConversationTags.emojiBody(ID), useUnmergedTree = true))
        assertEquals("padded body font size", 30.sp, layout.layoutInput.style.fontSize)
        assertEquals("padded body lines (drawn '${layout.layoutInput.text}')", 1, layout.lineCount)
        val reference = layoutOf(compose.onNodeWithTag(PADDED_REFERENCE, useUnmergedTree = true))
        val (large, regular) = layout.size to reference.size
        assertTrue(
            "padded body measured ${large.width}x${large.height}px is not twice ${regular.width}x${regular.height}px",
            abs(large.width - 2 * regular.width) <= SIZE_SLACK_PX &&
                abs(large.height - 2 * regular.height) <= SIZE_SLACK_PX,
        )
    }

    private fun sameColor(
        expected: Color,
        actual: Color,
    ): Boolean {
        val wanted = expected.toArgb()
        val found = actual.toArgb()
        return listOf(ALPHA_SHIFT, RED_SHIFT, GREEN_SHIFT, 0).all { shift ->
            abs(((wanted ushr shift) and CHANNEL_MASK) - ((found ushr shift) and CHANNEL_MASK)) <= CHANNEL_SLACK
        }
    }

    private fun assertColor(
        expected: Color,
        actual: Color,
        label: String,
    ) {
        assertTrue(
            "$label: actual=${actual.toArgb().toUInt().toString(16)}, expected=${expected.toArgb().toUInt().toString(16)}",
            sameColor(expected, actual),
        )
    }

    private companion object {
        const val ID = "emoji"
        const val ONE = "😂"
        const val FAMILY = "👨‍👩‍👧‍👦"
        const val TWO = "👍🏽❤️"
        const val THREE = "😂😂❤️"
        const val MIXED = "hi 🙂"
        const val PADDED = " 😂\n❤️ "
        const val PADDED_DRAWN = "😂 ❤️"
        const val PADDED_REFERENCE = "emoji.bubble.padded.reference"
        const val FIXTURE = "emoji.bubble.fixture"
        const val REFERENCE = "emoji.bubble.reference"
        const val INSET_DP = 32
        const val EDGE_PX = 2f
        const val SIZE_SLACK_PX = 3
        const val ALPHA_SHIFT = 24
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8
        const val CHANNEL_MASK = 0xff
        const val CHANNEL_SLACK = 4
    }
}
