package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.AttachmentImages
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-3.13-ANDROID over the production [ConversationScreen]: 96 retained rows (mixed-height text, quotes, timer and
 * safety-number system rows, view-once/voice/photo placeholders; expiry disabled, so no row may legitimately vanish)
 * flung fast in both directions, past both boundaries, while the typing row comes and goes, receipts move outgoing rows
 * forward and a placeholder's measured height changes. The rows live in a test-held state that is re-emitted the way
 * msgr.db's Flow re-emits on the route; [ConversationRetentionRouteTest] drives the same over the real route.
 * Stored ids, presented row ids and visible spans are tracked separately (ConversationRetentionSupport).
 */
@RunWith(AndroidJUnit4::class)
class ConversationRetentionTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val seed =
        retentionMessages(
            conversationId = "mara",
            selfAci = self,
            count = RETENTION_SCREEN_COUNT,
            withAttachments = true,
            outgoingStatus = MessageStatus.Sent,
        )
    private val storedIds = seed.map { it.id }
    private val oldest = seed.first().id
    private val newest = seed.last().id

    /** The screen's input rows, as the route's Flow would emit them. */
    private var messages by mutableStateOf(seed)
    private var typing by mutableStateOf(false)
    private var scrollTo by mutableStateOf<Pair<String, Int>?>(null)

    /** Every downloaded photo decodes to this square: far taller than the one-line "Downloading attachment" note. */
    private val photo = ImageBitmap(PHOTO_PX, PHOTO_PX)

    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private fun show() {
        compose.setContent {
            val state =
                ConversationUiState(
                    title = "Mara Okafor",
                    selfAci = self,
                    messages = messages,
                    peerTyping = typing,
                    scrollTo = scrollTo,
                    images = AttachmentImages { _, _ -> photo },
                )
            MsgrTheme { ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
        }
        compose.awaitNode(hasTestTag(ConversationTags.message(newest)))
        compose.waitForIdle()
    }

    /** The model (the screen's input) still holds exactly the seeded ids: nothing dropped, nothing doubled. */
    private fun assertModelWhole(label: String) {
        assertEquals("$label: model ids", storedIds, messages.map { it.id })
    }

    /**
     * AC1: repeated fast flings with direction reversals and both boundaries settle on a non-blank viewport with no
     * duplicated row; afterwards the seeded first ([oldest]) and last ([newest]) rows are each reachable, and a sweep
     * finds every seeded row presented once and on screen.
     */
    @Test
    fun repeatedFastBoundaryScrollingAndDirectionReversalKeepEveryRowReachable() {
        show()
        compose.assertViewportNotBlank("opened")

        compose.stressScroll(STRESS_ROUNDS, oldest, newest, "fast scrolling")

        compose.revealByKey(oldest, "seeded first message after scrolling")
        compose.assertViewportNotBlank("at the seeded first message")
        compose.revealByKey(newest, "seeded last message after scrolling")
        compose.assertViewportNotBlank("at the seeded last message")
        compose.sweep(storedIds, "after fast scrolling")
        assertModelWhole("after fast scrolling")
    }

    /**
     * AC2, typing: the typing row appearing and expiring while reading history moves no message (the reference stays
     * within 8dp), toggled mid-fling it loses or doubles no row, and at the newest message the newest bubble stays on
     * screen. A pinned-banner jump with the typing row shown lands its target as the bottom-most row — the
     * `index + 1` the typing row adds to the reversed list (ConversationScreen's scrollTo effect).
     */
    @Test
    fun theTypingRowAppearingAndExpiringDuringScrollingShiftsAndLosesNoRow() {
        show()
        repeat(TOGGLES) { round ->
            typing = !typing
            compose.waitForIdle()
            val row = compose.requireSpan(ConversationTags.message(newest), "at the newest, typing=$typing")
            val list = compose.requireSpan(ConversationTags.LIST, "at the newest, typing=$typing")
            assertTrue("toggle ${round + 1}: newest $newest left the screen (row $row, list $list)", row.intersects(list))
        }
        typing = false

        compose.revealByKey(HISTORY_ID, "reading history")
        val reference = compose.captureReference()
        repeat(TOGGLES) { round ->
            typing = !typing
            compose.waitForIdle()
            compose.assertReferenceHeld(reference, newest, "typing=$typing while reading history, round ${round + 1}")
        }

        compose.stressScroll(STRESS_ROUNDS, oldest, newest, "typing toggled mid-fling") { typing = !typing }

        listOf(true, false).forEachIndexed { i, shown ->
            compose.revealByKey(newest, "back to the newest before the banner jump")
            typing = shown
            scrollTo = BANNER_TARGET to i
            compose.waitForIdle()
            val bottom = compose.captureReference().id
            assertEquals("banner jump with typing=$shown: bottom-most fully visible row", BANNER_TARGET, bottom)
        }
        compose.sweep(storedIds, "after typing changes")
        assertModelWhole("after typing changes")
    }

    /**
     * AC2, receipts: outgoing rows moving Sent → Delivered → Read re-emit the list while reading history (the reference
     * stays within 8dp) and mid-fling; the presented ids stay the stored ids, each once.
     */
    @Test
    fun receiptChangesDuringScrollingLoseNoRowAndDuplicateNone() {
        show()
        compose.revealByKey(HISTORY_ID, "reading history")
        val reference = compose.captureReference()
        listOf(MessageStatus.Delivered, MessageStatus.Read).forEach { status ->
            messages = receipt(messages, status) { true }
            compose.waitForIdle()
            compose.assertReferenceHeld(reference, newest, "receipt to $status while reading history")
            compose.assertNoDuplicateRows("receipt to $status while reading history")
        }

        // Start the mid-fling receipts from Sent again, so each batch has somewhere to move.
        messages = seed
        compose.stressScroll(STRESS_ROUNDS, oldest, newest, "receipts mid-fling") { step ->
            val target = if (step % 2 == 0) MessageStatus.Delivered else MessageStatus.Read
            messages = receipt(messages, target) { index -> index % RECEIPT_BATCHES == step % RECEIPT_BATCHES }
        }
        compose.sweep(storedIds, "after receipts")
        assertModelWhole("after receipts")
        val moved = messages.count { it.senderAci == self && it.status != null && it.status != MessageStatus.Sent }
        assertTrue("receipts mid-fling moved no outgoing row forward ($moved moved)", moved > 0)
    }

    /**
     * AC2, attachment height: a photo placeholder that finishes downloading grows from the one-line note to the photo —
     * a MEASURED height change, asserted — and its neighbours stay reachable, each presented once; then every
     * placeholder flips between the two heights mid-fling, and the sweep still finds every row once and on screen.
     */
    @Test
    fun attachmentHeightChangesDuringScrollingKeepNeighboursReachable() {
        show()
        val before = compose.revealByKey(ATTACHMENT_ID, "photo placeholder before download").height

        messages = withAttachmentState(messages, AttachmentState.Ready) { it == ATTACHMENT_ID }
        var after = before
        runCatching {
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                after = compose.spanOf(ConversationTags.message(ATTACHMENT_ID))?.height ?: before
                after != before
            }
        }
        assertTrue(
            "measured height of $ATTACHMENT_ID unchanged by its photo (before ${before}px, after ${after}px)",
            after != before,
        )
        NEIGHBOURS.forEach { compose.revealByKey(it, "neighbour of the resized $ATTACHMENT_ID") }
        compose.assertNoDuplicateRows("after the resize")

        compose.stressScroll(STRESS_ROUNDS, oldest, newest, "placeholders resized mid-fling") { step ->
            val state = if (step % 2 == 0) AttachmentState.Pending else AttachmentState.Ready
            messages = withAttachmentState(messages, state) { true }
        }
        compose.sweep(storedIds, "after attachment height changes")
        assertModelWhole("after attachment height changes")
    }

    /** [rows] with the outgoing rows whose position among them passes [pick] moved towards [status]. */
    private fun receipt(
        rows: List<MessageRow>,
        status: MessageStatus,
        pick: (Int) -> Boolean,
    ): List<MessageRow> = rows.mapIndexed { index, row ->
        val outgoing = row.senderAci == self && row.status != null
        if (outgoing && pick(index)) row.copy(status = row.status?.advance(status)) else row
    }

    /** [rows] with the photo of every attachment row whose id passes [pick] set to [state]. */
    private fun withAttachmentState(
        rows: List<MessageRow>,
        state: AttachmentState,
        pick: (String) -> Boolean,
    ): List<MessageRow> = rows.map { row ->
        if (row.kind == MessageKind.Attachment && pick(row.id)) {
            row.copy(attachments = row.attachments.map { it.copy(state = state) })
        } else {
            row
        }
    }

    private companion object {
        const val STRESS_ROUNDS = 4
        const val TOGGLES = 4
        const val RECEIPT_BATCHES = 3

        /** A mid-history text row to read at: far from both ends of the 96. */
        const val HISTORY_ID = "h48"

        /** A short text row ("Row 40") the banner jumps to. */
        const val BANNER_TARGET = "h40"

        /** A photo placeholder mid-history, and the rows either side of it. */
        const val ATTACHMENT_ID = "h47"
        val NEIGHBOURS = listOf("h46", "h48")

        /** The decoded photo's side in pixels. */
        const val PHOTO_PX = 600
    }
}
