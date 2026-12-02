package app.msgr.android

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.LocalConversationListState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * What a new newest message does to the list (split from ConversationScreenTest for the 800-line cap).
 * MSGR-3.10-ANDROID: a message the user SENDS scrolls the list to the bottom; an older page, a status change, the
 * newest row expiring and re-entering composition move nothing. MSGR-21.4-ANDROID supersedes its received half: a
 * message RECEIVED while the list is scrolled away from the bottom leaves the reading position alone and shows the
 * conversation.newMessages pill ("1 new message", "2 new messages") centred above the composer; a tap on it, or
 * scrolling to the bottom, hides it. Positions are MEASURED from the laid-out tree; the received-while-away cases also
 * read the list's own first visible item through LocalConversationListState (AC1's "first visible item is unchanged").
 */
@RunWith(AndroidJUnit4::class)
class ConversationNewestArrivalTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"

    /** The state the tests push new values into, as the route's Flow would (MSGR-3.10-ANDROID). */
    private var live by mutableStateOf(state(emptyList()))

    /** The message list's own state, provided to the screen by [showLive] through LocalConversationListState. */
    private var listState: LazyListState? = null

    private fun state(messages: List<MessageRow>) = ConversationUiState(
        title = "Mara Okafor",
        selfAci = self,
        verified = true,
        timerSeconds = ConversationFixture.WEEK_SECONDS,
        messages = messages,
    )

    /** [count] text rows from Mara, ids "[prefix]0".."[prefix]N", one minute apart from [startHour]:00. */
    private fun page(
        prefix: String,
        count: Int,
        startHour: Int,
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

    /** One received row from Mara, as an arrival appends it. */
    private fun received(id: String) = page(id, 1, startHour = 12).single().copy(id = id, body = "Received $id")

    /** [live] on screen with a composer whose Send appends an outgoing row to [live], as msgr.db's Flow would. */
    private fun showLive(peerTyping: Boolean) {
        live = state(page("m", 60, startHour = 10)).copy(peerTyping = peerTyping)
        compose.setContent {
            var composer by remember { mutableStateOf(ComposerState()) }
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) {
                        composer = composer.copy(text = text)
                    }

                    override fun onSend() {
                        val outgoing =
                            MessageRow(
                                id = "sent",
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
            val list = rememberLazyListState().also { listState = it }
            CompositionLocalProvider(LocalConversationListState provides list) {
                MsgrTheme { ConversationScreen(live, composer, actions, ConversationFormat(ZoneOffset.UTC)) }
            }
        }
    }

    /** The list's first visible item as LazyListState reports it: key, index, scroll offset, plus the item count. */
    private data class FirstVisible(
        val key: Any?,
        val index: Int,
        val offset: Int,
        val total: Int,
    )

    private fun firstVisible(): FirstVisible = compose.runOnIdle {
        val list = checkNotNull(listState) { "showLive did not provide the list state" }
        FirstVisible(
            key = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }?.key,
            index = list.firstVisibleItemIndex,
            offset = list.firstVisibleItemScrollOffset,
            total = list.layoutInfo.totalItemsCount,
        )
    }

    /**
     * AC1 read from the list itself: the first visible item is the same row at the same scroll offset, its index moved
     * up by exactly the [added] rows inserted below it (item 0 is the bottom of the reversed list), and the list holds
     * [added] more items.
     */
    private fun assertFirstVisibleHeld(
        before: FirstVisible,
        added: Int,
        label: String,
    ) {
        val after = firstVisible()
        assertEquals("$label: first visible item key", before.key, after.key)
        assertEquals("$label: first visible item scroll offset", before.offset, after.offset)
        assertEquals("$label: first visible item index", before.index + added, after.index)
        assertEquals("$label: list item count", before.total + added, after.total)
    }

    /** [showLive], scrolled far up to "m message 5". */
    private fun showLiveScrolledAway(peerTyping: Boolean) {
        showLive(peerTyping)
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText(ANCHOR_TEXT))
        compose.waitForIdle()
        compose.onNodeWithText(ANCHOR_TEXT).assertIsDisplayed()
        assertEquals("newest row fully visible before any new message", false, fullyInList("m59"))
        assertNoPill("scrolled away, before any new message")
    }

    /** The laid-out top of message [id]'s row in root pixels (unclipped), or a named failure when it is not composed. */
    private fun rowTop(id: String): Float = compose
        .onAllNodesWithTag(ConversationTags.message(id))
        .fetchSemanticsNodes()
        .singleOrNull()
        ?.positionInRoot
        ?.y ?: throw AssertionError("message $id is not composed")

    /**
     * True when message [id]'s row lies wholly inside the list's viewport. Unclipped position + size, because a
     * semantics node's boundsInRoot is clipped to the list and would call a half-hidden bubble "inside".
     */
    private fun fullyInList(id: String): Boolean {
        val row =
            compose
                .onAllNodesWithTag(ConversationTags.message(id))
                .fetchSemanticsNodes()
                .singleOrNull() ?: return false
        val list = compose.onNodeWithTag(ConversationTags.LIST).fetchSemanticsNode()
        val top = row.positionInRoot.y
        val listTop = list.positionInRoot.y
        return top >= listTop && top + row.size.height <= listTop + list.size.height
    }

    /** Waits (bounded) for the animated scroll to bring message [id] fully into view, naming it on a timeout. */
    private fun awaitFullyInList(id: String) {
        runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { fullyInList(id) } }
        assertEquals("message $id fully visible in the list", true, fullyInList(id))
    }

    private fun pillShown() = compose.onAllNodesWithTag(ConversationTags.NEW_MESSAGES).fetchSemanticsNodes().isNotEmpty()

    /** Waits (bounded) for the pill to read [text], naming the text on a timeout. */
    private fun awaitPill(text: String) {
        runCatching {
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose
                    .onAllNodes(hasTestTag(ConversationTags.NEW_MESSAGES) and hasText(text))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
        }
        assertEquals("conversation.newMessages pill reading \"$text\" shown", true, pillShown())
        compose.onNodeWithTag(ConversationTags.NEW_MESSAGES).assertTextEquals(text)
    }

    /** Waits (bounded) for the pill to go, naming [label] on a timeout. */
    private fun awaitPillGone(label: String) {
        runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { !pillShown() } }
        assertNoPill(label)
    }

    private fun assertNoPill(label: String) {
        compose.waitForIdle()
        assertEquals("$label: conversation.newMessages pill shown", false, pillShown())
    }

    /** The anchor row has not moved: same laid-out top, within rounding. */
    private fun assertAnchorHeld(
        before: Float,
        label: String,
    ) {
        compose.onNodeWithText(ANCHOR_TEXT).assertIsDisplayed()
        val after = rowTop("m5")
        assertTrue("$label: \"$ANCHOR_TEXT\" moved from ${before}px to ${after}px", abs(after - before) <= SUBPIXEL)
    }

    /**
     * The pill's measured geometry: 44dp tall, horizontally centred on the list, its bottom inside the list slot and
     * above the composer field; filled with the accent, its label drawn in the on-accent ink.
     */
    private fun assertPillGeometryAndColors() {
        val pill = compose.onNodeWithTag(ConversationTags.NEW_MESSAGES).assertIsDisplayed()
        pill.assertHeightIsEqualTo(PILL_HEIGHT)
        val bounds = pill.fetchSemanticsNode().boundsInRoot
        val list = compose.onNodeWithTag(ConversationTags.LIST).fetchSemanticsNode().boundsInRoot
        val field = compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "pill centre ${bounds.center.x}px is not the list's centre ${list.center.x}px",
            abs(bounds.center.x - list.center.x) <= 1f,
        )
        assertTrue("pill bottom ${bounds.bottom}px below the list bottom ${list.bottom}px", bounds.bottom <= list.bottom)
        assertTrue("pill top ${bounds.top}px above the list's top ${list.top}px", bounds.top >= list.top)
        assertTrue("pill bottom ${bounds.bottom}px overlaps the field top ${field.top}px", bounds.bottom <= field.top)

        val image = pill.captureToImage().asAndroidBitmap()
        // Mid-width, an eighth down: inside the fully rounded shape and clear of the centred label.
        val x = image.width / 2
        val y = image.height / FILL_ROW_DIVISOR
        val fill = image.getPixel(x, y)
        // MSGR-27.11-ANDROID: the pill is the accent fade; the expected colour is the fade at this very pixel.
        val fade = fadeArgb(devicePalette(), image.width, image.height, x, y)
        assertTrue("pill fill ${hex(fill)} is not the accent fade ${hex(fade)}", nearColor(fill, fade))
        val ink = devicePalette().onAccent.toArgb()
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        assertTrue("no pixel of the pill's label is the on-accent ink ${hex(ink)}", pixels.any { sameColor(it, ink) })
    }

    /** MSGR-3.10-ANDROID AC1, kept: sending from far up the history scrolls the new message fully into view. */
    @Test
    fun sendingWhileScrolledAwayScrollsTheSentMessageFullyIntoView() {
        showLiveScrolledAway(peerTyping = false)

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput("On my way")
        compose.onNodeWithContentDescription("Send").performClick()

        awaitFullyInList("sent")
        assertEquals("newest row", "sent", live.messages.last().id)
        compose.onNode(hasText(ANCHOR_TEXT)).assertDoesNotExist()
        assertNoPill("after sending")
    }

    /**
     * MSGR-21.4-ANDROID AC1 (replaces MSGR-3.10's "a received message scrolls from far up"): the first visible row
     * stays where it was, the rows are added, the pill counts "1 new message" then "2 new messages", and a tap on it
     * lands on the newest row and hides it. MSGR-11.102-ANDROID: both counts expose a polite live region, button role
     * and click action for accessibility services.
     */
    @Test
    fun receivingWhileScrolledAwayKeepsThePlaceAndShowsTheNewMessagesPill() {
        showLiveScrolledAway(peerTyping = false)
        val anchor = rowTop("m5")
        val first = firstVisible()
        assertTrue("scrolled away: first visible item ${first.key} is a message row", first.key is String)

        live = live.copy(messages = live.messages + received("in0"))
        awaitPill("1 new message")
        compose
            .onNodeWithTag(ConversationTags.NEW_MESSAGES)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction()
        assertAnchorHeld(anchor, "after the first arrival")
        assertFirstVisibleHeld(first, added = 1, "after the first arrival")
        assertEquals("first arrival not scrolled into view", false, fullyInList("in0"))
        assertPillGeometryAndColors()

        live = live.copy(messages = live.messages + received("in1"))
        awaitPill("2 new messages")
        compose
            .onNodeWithTag(ConversationTags.NEW_MESSAGES)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction()
        assertAnchorHeld(anchor, "after the second arrival")
        assertFirstVisibleHeld(first, added = 2, "after the second arrival")
        assertEquals("rows added", listOf("in0", "in1"), live.messages.takeLast(2).map { it.id })

        compose.onNodeWithTag(ConversationTags.NEW_MESSAGES).performClick()
        awaitFullyInList("in1")
        awaitPillGone("after tapping the pill")
        val landed = firstVisible()
        assertEquals("after tapping the pill: at the newest row (index, offset)", 0 to 0, landed.index to landed.offset)
        assertEquals("after tapping the pill: first visible item", "in1", landed.key)
        compose.onNode(hasText(ANCHOR_TEXT)).assertDoesNotExist()
    }

    /** MSGR-21.4-ANDROID AC1: reaching the bottom by scrolling hides the pill too. */
    @Test
    fun scrollingToTheBottomHidesTheNewMessagesPill() {
        showLiveScrolledAway(peerTyping = false)

        live = live.copy(messages = live.messages + received("in0"))
        awaitPill("1 new message")

        compose.onNodeWithTag(ConversationTags.LIST).performScrollToIndex(0)
        awaitFullyInList("in0")
        awaitPillGone("after scrolling to the bottom")
    }

    /**
     * The received-from-far-up case with the typing row shown: the list holds, the pill shows; its tap lands on the
     * newest message fully visible above the typing row (MSGR-3.10's typing-row expectation, now reached by the tap).
     */
    @Test
    fun receivingWhilePeerTypesShowsThePillThenItsTapKeepsTheNewMessageAboveTheTypingRow() {
        showLiveScrolledAway(peerTyping = true)
        val anchor = rowTop("m5")
        val first = firstVisible()

        live = live.copy(messages = live.messages + received("in0"))
        awaitPill("1 new message")
        assertAnchorHeld(anchor, "with the peer typing")
        assertFirstVisibleHeld(first, added = 1, "with the peer typing")

        compose.onNodeWithTag(ConversationTags.NEW_MESSAGES).performClick()
        awaitFullyInList("in0")
        compose.onNodeWithText("Mara is typing").assertIsDisplayed()
        awaitPillGone("after tapping the pill with the peer typing")
    }

    /** At the bottom already, a received message still scrolls into view as before, and no pill shows. */
    @Test
    fun receivingAtTheBottomScrollsTheNewMessageIntoViewWithoutAPill() {
        showLive(peerTyping = false)
        compose.waitForIdle()
        assertEquals("newest row fully visible at the bottom", true, fullyInList("m59"))

        live = live.copy(messages = live.messages + received("in0"))
        awaitFullyInList("in0")
        assertNoPill("received at the bottom")
    }

    /** MSGR-21.4-ANDROID AC1: opening a conversation (empty, then its rows, as the route emits) never shows the pill. */
    @Test
    fun openingAConversationNeverShowsThePill() {
        live = state(page("m", 60, startHour = 10))
        compose.setContent {
            var loaded by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { loaded = true }
            val shown = if (loaded) live else live.copy(messages = emptyList())
            MsgrTheme { ConversationScreen(shown, ComposerState(), noActions, ConversationFormat(ZoneOffset.UTC)) }
        }
        compose.awaitNode(hasTestTag(ConversationTags.message("m59")))
        assertNoPill("on open")
    }

    /**
     * MSGR-3.10-ANDROID, kept: the scroll is keyed on the NEWEST message, so an older page arriving or a status change on
     * an existing row leaves the user where they were reading — and (MSGR-21.4-ANDROID) shows no pill.
     */
    @Test
    fun anOlderPageOrAStatusChangeDoesNotScrollTheList() {
        showLiveScrolledAway(peerTyping = false)

        live = live.copy(messages = page("o", 20, startHour = 8) + live.messages)
        compose.waitForIdle()
        compose.onNodeWithText(ANCHOR_TEXT).assertIsDisplayed()
        assertEquals("newest row after an older page", false, fullyInList("m59"))
        assertNoPill("after an older page")

        live = live.copy(messages = live.messages.map { if (it.id == "m59") it.copy(status = MessageStatus.Read) else it })
        compose.waitForIdle()
        compose.onNodeWithText(ANCHOR_TEXT).assertIsDisplayed()
        assertEquals("newest row after a status change", false, fullyInList("m59"))
        assertNoPill("after a status change")
    }

    /** MSGR-3.10-ANDROID, kept: the newest row expiring makes an older row newest; no scroll, no pill. */
    @Test
    fun theNewestRowExpiringDoesNotScrollTheList() {
        showLiveScrolledAway(peerTyping = false)

        live = live.copy(messages = live.messages.dropLast(1))
        compose.waitForIdle()

        compose.onNodeWithText(ANCHOR_TEXT).assertIsDisplayed()
        assertEquals("new newest row after the old one expired", false, fullyInList("m58"))
        assertNoPill("after the newest row expired")
    }

    /**
     * MSGR-3.10-ANDROID, kept: the list re-entering composition (back from the timer screen, a rotation) restores its
     * position; the route's empty-then-loaded emission must not scroll it back to the bottom, nor show a pill.
     */
    @Test
    fun reEnteringCompositionKeepsTheRestoredPosition() {
        live = state(page("m", 60, startHour = 10))
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            // As ConversationRoute: every (re)entry starts from an empty list, then the loaded rows arrive.
            var loaded by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { loaded = true }
            val shown = if (loaded) live else live.copy(messages = emptyList())
            MsgrTheme { ConversationScreen(shown, ComposerState(), noActions, ConversationFormat(ZoneOffset.UTC)) }
        }
        compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText(ANCHOR_TEXT))
        compose.onNodeWithText(ANCHOR_TEXT).assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithText(ANCHOR_TEXT).assertIsDisplayed()
        assertEquals("newest row after re-entering composition", false, fullyInList("m59"))
        assertNoPill("after re-entering composition")
    }

    private val noActions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private companion object {
        /** The far-up row the reading tests scroll to and hold. */
        const val ANCHOR_TEXT = "m message 5"

        /** The ticket's pill height. */
        val PILL_HEIGHT = 44.dp
        const val FILL_ROW_DIVISOR = 8
    }
}
