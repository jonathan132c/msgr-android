package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.TypingAction
import app.msgr.core.messaging.TypingScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Typing in the chat list (MSGR-22.1-ANDROID AC1, AC2, AC3, AC5) on a registered device: MainActivity's Chats tab over
 * a real, freshly created msgr.db, the rows seeded through ConversationDao, and every typing signal injected into the
 * production messaging runtime's ONE typing map (MessagingRuntime.typing — the map MessageReceiver and GroupReceiver
 * write), so the row reacts through Messaging.typingVersion exactly as it does to a received document. Every check
 * waits on the node it needs, bounded, never on a sleep; an absence is checked only after a control row drew its
 * typing in the same pass.
 */
@RunWith(AndroidJUnit4::class)
class ChatListTypingTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val now = System.currentTimeMillis()

    private val mara =
        ConversationRow(
            id = "mara",
            peerAci = MARA,
            title = "Mara Okafor",
            unreadCount = 2,
            previewKind = "text",
            previewText = PREVIEW,
            lastMessageAt = now,
        )
    private val dad =
        ConversationRow(
            id = "dad",
            peerAci = DAD,
            title = "Dad",
            previewKind = "text",
            previewText = "Voice message",
            lastMessageAt = now - HOUR_MS,
        )
    private val priya =
        ConversationRow(
            id = "priya",
            peerAci = PRIYA,
            title = "Priya Lal",
            previewKind = "text",
            previewText = "See you Monday",
            lastMessageAt = now - 2 * HOUR_MS,
            draft = DRAFT,
        )

    private fun runtime(): MessagingRuntime = runBlocking { checkNotNull(Messaging.get(targetContext())) }

    private fun typing(
        scope: TypingScope,
        aci: String,
        action: TypingAction = TypingAction.Started,
    ) = runtime().typing.onReceived(scope, aci, action)

    private fun direct(aci: String) = TypingScope.Direct(aci)

    private fun typingIn(rowId: String): SemanticsMatcher = hasTestTag(ChatListTags.TYPING) and
        hasAnyAncestor(chatRow(rowId))

    private fun typingTextIn(rowId: String): SemanticsMatcher = hasTestTag(ChatListTags.TYPING_TEXT) and
        hasAnyAncestor(chatRow(rowId))

    private fun previewIn(
        rowId: String,
        text: String,
    ): SemanticsMatcher = hasTestTag(ChatListTags.PREVIEW_TEXT) and hasText(text) and hasAnyAncestor(chatRow(rowId))

    private fun count(matcher: SemanticsMatcher): Int = compose
        .onAllNodes(matcher, useUnmergedTree = true)
        .fetchSemanticsNodes()
        .size

    /** Waits (bounded) for a node in the unmerged tree: the row's text nodes are merged into its clickable row. */
    private fun awaitUnmerged(matcher: SemanticsMatcher) = compose.waitUntil(ASYNC_TIMEOUT_MS) { count(matcher) > 0 }

    private fun awaitGone(matcher: SemanticsMatcher) = compose.waitUntil(ASYNC_TIMEOUT_MS) { count(matcher) == 0 }

    private fun launch(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            // The route and this test share the one runtime (and so the one typing map).
            runtime()
            block()
        }
    }

    private fun setTypingIndicators(on: Boolean) = runBlocking {
        withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).privacy }.setTypingIndicators(on)
    }

    @Test
    fun aDirectStartedShowsExactlyTypingInAccentWithHiddenDotsAndLeavesTimeBadgeAndOtherRows() {
        seedConversations(mara, dad, priya)
        launch {
            compose.awaitNode(chatRow("mara"))
            // Before typing the badge describes itself.
            val before = compose.onNode(chatRow("mara")).fetchSemanticsNode().config
            assertEquals(
                "row descriptions before typing",
                listOf("2 unread messages"),
                before.getOrNull(SemanticsProperties.ContentDescription),
            )
            typing(direct(MARA), MARA)

            awaitUnmerged(typingTextIn("mara"))
            compose.onNode(typingTextIn("mara"), useUnmergedTree = true).assertTextEquals("typing")
            // Measured colour, not presence: some glyph pixel of the text is exactly the flat accent #7DBDF8 (bounded wait
            // while the 180 ms swap-in fade finishes).
            val text = compose.onNode(typingTextIn("mara"), useUnmergedTree = true)
            compose.waitUntil(ASYNC_TIMEOUT_MS) { text.captureToImage().asAndroidBitmap().has(ACCENT) }
            // Three dots, each carrying nothing but its test tag: hidden from TalkBack.
            repeat(3) { index ->
                val dot = hasTestTag(ChatListTags.typingDot(index)) and hasAnyAncestor(chatRow("mara"))
                val config = compose.onNode(dot, useUnmergedTree = true).fetchSemanticsNode().config
                val keys = config.map { it.key.name }
                assertEquals("dot $index semantics", listOf(SemanticsProperties.TestTag.name), keys)
                assertTrue("dot $index does not clear its semantics", config.isClearingSemantics)
            }
            // Time and badge unchanged; what TalkBack reads (the merged row) is ONE description ending with the typing
            // text — the badge's own "2 unread messages" folded into it — and the row is no live region.
            val time = ChatTimeFormatter(clock = System::currentTimeMillis).format(now)
            compose.onAllNodes(hasText(time) and hasAnyAncestor(chatRow("mara")), true).assertCountEquals(1)
            val row = compose.onNode(chatRow("mara")).fetchSemanticsNode().config
            assertEquals(
                "row description",
                listOf("Mara Okafor, $time, 2 unread, typing"),
                row.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals("live region on the row", null, row.getOrNull(SemanticsProperties.LiveRegion))
            // No other row shows typing; theirs still show their previews.
            compose.onAllNodes(hasTestTag(ChatListTags.TYPING), useUnmergedTree = true).assertCountEquals(1)
            compose.onAllNodes(previewIn("dad", "Voice message"), true).assertCountEquals(1)
            compose.onAllNodes(previewIn("priya", "Draft: $DRAFT"), true).assertCountEquals(1)
        }
    }

    @Test
    fun stoppedOrAMessageClearTheRowBackToItsPreviewAndADraftRowBackToItsDraft() {
        seedConversations(mara, priya)
        launch {
            compose.awaitNode(chatRow("mara"))
            typing(direct(MARA), MARA)
            typing(direct(PRIYA), PRIYA)
            awaitUnmerged(typingIn("mara"))
            awaitUnmerged(typingIn("priya"))
            awaitGone(previewIn("priya", "Draft: $DRAFT"))

            typing(direct(MARA), MARA, TypingAction.Stopped)
            awaitGone(typingIn("mara"))
            awaitUnmerged(previewIn("mara", PREVIEW))

            // A message from Priya in her conversation: MessageReceiver's clear(conversation, aci).
            runtime().typing.clear(direct(PRIYA), PRIYA)
            awaitGone(typingIn("priya"))
            awaitUnmerged(previewIn("priya", "Draft: $DRAFT"))
            assertEquals("entries left", emptyMap<TypingScope, List<String>>(), runtime().typing.snapshot())
        }
    }

    @Test
    fun aGroupReadsOneThenTwoMemberFirstNamesThenACountInThatOrder() {
        // Members are named by their direct chats' titles, as the group's system rows name them.
        val ines = ConversationRow(id = "ines", peerAci = INES, title = "Ines Duarte", lastMessageAt = now - HOUR_MS * 3)
        val jonas = ConversationRow(id = "jonas", peerAci = JONAS, title = "Jonas Reyes", lastMessageAt = now - HOUR_MS)
        val union =
            ConversationRow(
                id = GROUP,
                kind = ConversationKind.Group,
                title = "Tenants Union",
                previewKind = "text",
                previewText = "Bring the sign-in sheet",
                lastMessageAt = now - HOUR_MS,
            )
        seedConversations(union, ines, jonas)
        launch {
            compose.awaitNode(chatRow(GROUP))
            val group = TypingScope.Group(GROUP)
            val copies = mutableListOf<String>()
            listOf(INES to "Ines is typing", JONAS to "Ines and Jonas are typing", AMA to "3 people are typing")
                .forEach { (aci, copy) ->
                    typing(group, aci)
                    awaitUnmerged(typingTextIn(GROUP) and hasText(copy))
                    copies += copy
                }
            assertEquals(
                "group copies in order",
                listOf("Ines is typing", "Ines and Jonas are typing", "3 people are typing"),
                copies,
            )
            // Group typing is the group's entry only: neither member's 1:1 row shows typing.
            compose.onAllNodes(hasTestTag(ChatListTags.TYPING), useUnmergedTree = true).assertCountEquals(1)
        }
    }

    @Test
    fun withTypingIndicatorsTurnedOffNoRowShowsTypingWhileItsEntryStaysNonEmpty() {
        seedConversations(mara, dad)
        launch {
            compose.awaitNode(chatRow("mara"))
            typing(direct(MARA), MARA)
            awaitUnmerged(typingIn("mara"))

            setTypingIndicators(false)

            awaitGone(hasTestTag(ChatListTags.TYPING))
            awaitUnmerged(previewIn("mara", PREVIEW))
            assertEquals("Mara's entry", listOf(MARA), runtime().typing.typers(direct(MARA)))
            typing(direct(DAD), DAD)
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag(ChatListTags.TYPING), useUnmergedTree = true).assertCountEquals(0)
        }
    }

    @Test
    fun aMutedRowNeverShowsTypingWhileItsEntryIsNonEmpty() {
        seedConversations(mara.copy(muted = true), dad)
        launch {
            compose.awaitNode(chatRow("mara"))
            typing(direct(MARA), MARA)
            typing(direct(DAD), DAD)

            // The control row drew its typing in the same pass, so the muted row's absence is not a timing accident.
            awaitUnmerged(typingIn("dad"))
            compose.onAllNodes(typingIn("mara"), useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodes(previewIn("mara", PREVIEW), true).assertCountEquals(1)
            assertEquals("Mara's entry", listOf(MARA), runtime().typing.typers(direct(MARA)))
        }
    }

    @Test
    fun aBlockedOrRequestRowNeverShowsTypingWhileItsEntryIsNonEmpty() {
        val blocked = mara.copy(id = "blocked", peerAci = BLOCKED, blocked = true)
        val request = mara.copy(id = "request", peerAci = REQUEST, request = true)
        seedConversations(blocked, request, dad)
        launch {
            compose.awaitNode(chatRow("dad"))
            typing(direct(BLOCKED), BLOCKED)
            typing(direct(REQUEST), REQUEST)
            typing(direct(DAD), DAD)

            awaitUnmerged(typingIn("dad"))
            compose.onAllNodes(hasTestTag(ChatListTags.TYPING), useUnmergedTree = true).assertCountEquals(1)
            compose.onAllNodes(typingIn("blocked"), useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodes(typingIn("request"), useUnmergedTree = true).assertCountEquals(0)
            assertEquals("entries", 3, runtime().typing.snapshot().size)
        }
    }

    private fun Bitmap.has(argb: Int): Boolean = (0 until width).any { x ->
        (0 until height).any { y -> getPixel(x, y) == argb }
    }

    private companion object {
        const val PREVIEW = "Call me when you're free"
        const val DRAFT = "I can cover Thursday if"
        const val MARA = "00000000-0000-4000-8000-0000000000c1"
        const val DAD = "00000000-0000-4000-8000-0000000000c2"
        const val PRIYA = "00000000-0000-4000-8000-0000000000c3"
        const val INES = "00000000-0000-4000-8000-0000000000c4"
        const val JONAS = "00000000-0000-4000-8000-0000000000c5"
        const val AMA = "00000000-0000-4000-8000-0000000000c6"
        const val BLOCKED = "00000000-0000-4000-8000-0000000000c7"
        const val REQUEST = "00000000-0000-4000-8000-0000000000c8"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"

        /** The theme's flat accent (#7DBDF8 in the dark variant), opaque, for the device's light/dark setting. */
        val ACCENT: Int get() = devicePalette().accent.toArgb()
    }
}
