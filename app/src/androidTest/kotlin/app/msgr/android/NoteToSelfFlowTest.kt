package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Note to Self on a registered account (MSGR-3.20-ANDROID), over the app's own msgr.db, Messaging runtime and MsgrHttp
 * against SeededCredentialsRule's local TLS relay (every route 404, so a request the self send must not make would
 * fail it). Before the fix nothing created the kind-self row, so the chat list had no "Note to Self" to open (the first
 * red), and a self-addressed send ended as InvalidResponse on every attempt (SelfNoteSendTest pins that half on the
 * JVM). Every wait is on the node or the stored row it needs, bounded by [ASYNC_TIMEOUT_MS] — never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class NoteToSelfFlowTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val noteToSelf: SemanticsMatcher = hasText(ChatListFormat.NOTE_TO_SELF)

    /** The one kind-self row msgr.db holds, or null while none exists. */
    private fun selfRow(): ConversationRow? = storedConversations().singleOrNull { it.kind == ConversationKind.Self }

    /** The stored messages of conversation [id], oldest first. */
    private fun storedMessages(id: String): List<MessageRow> = runBlocking {
        MsgrDb.get(targetContext()).messages.observeMessages(id, MESSAGE_LIMIT).first()
    }

    /**
     * The message row of [id] (a plain column: its bubble's text lives in descendant nodes) holding [body] and the
     * outgoing meta line "HH:mm · Sent" (content, not mere presence).
     */
    private fun sentBubble(
        id: String,
        body: String,
    ): SemanticsMatcher {
        val meta = hasTextMatching(Regex("""\d\d:\d\d · Sent"""))
        return hasTestTag(ConversationTags.message(id)) and
            hasAnyDescendant(meta) and
            hasAnyDescendant(hasText(body, substring = true))
    }

    @Test
    fun aTextSentToNoteToSelfIsSentSurvivesARestartAndIsTheChatListPreview() {
        val body = "Pick up the dry cleaning before Friday"
        val sendLabel = targetContext().getString(R.string.conversation_send)
        lateinit var conversationId: String
        lateinit var messageId: String

        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            // The red before the fix: no kind-self row, so no "Note to Self" row ever appears.
            compose.awaitNode(noteToSelf)
            val row = checkNotNull(selfRow()) { "no kind-self row in msgr.db: ${storedConversations()}" }
            conversationId = row.id
            assertEquals("Note to Self's peer", SERVED_ACI, row.peerAci)
            assertTrue("Note to Self is pinned: $row", row.pinned)
            assertFalse("Note to Self is never verified: $row", row.verified)
            assertFalse("Note to Self is never a request: $row", row.request)

            compose.onNode(chatRow(conversationId) and noteToSelf).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
            compose.onNode(hasTestTag(ConversationTags.COMPOSER_FIELD)).performTextInput(body)
            compose.awaitNode(hasContentDescription(sendLabel) and hasClickAction())
            compose.onNode(hasContentDescription(sendLabel) and hasClickAction()).performClick()

            // The outbox's first attempt is due 1 s after enqueue; wait on the stored row's own status.
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                storedMessages(conversationId).any { it.body == body && it.status == MessageStatus.Sent }
            }
            val stored = storedMessages(conversationId).single { it.body == body }
            messageId = stored.id
            assertEquals("stored status: $stored", MessageStatus.Sent, stored.status)
            assertEquals("sender", SERVED_ACI, stored.senderAci)
            compose.awaitNode(sentBubble(messageId, body))
        }

        // The restart: the activity is gone and msgr.db closed, so the next launch reopens it as a new process would.
        closeMsgrDb()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            compose.awaitNode(chatRow(conversationId) and noteToSelf and hasText(body))
            val row = checkNotNull(selfRow()) { "kind-self row lost across the restart: ${storedConversations()}" }
            assertEquals("Note to Self's id after the restart", conversationId, row.id)
            assertEquals("the chat-list row's preview text", body, row.previewText)
            val selfRows = storedConversations().count { it.kind == ConversationKind.Self }
            assertEquals("kind-self rows after the restart", 1, selfRows)

            compose.onNode(chatRow(conversationId) and noteToSelf).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.awaitNode(sentBubble(messageId, body))
            assertEquals(
                "stored status after the restart",
                MessageStatus.Sent,
                storedMessages(conversationId).single { it.id == messageId }.status,
            )
        }
    }

    /**
     * MSGR-11.88-ANDROID: deleting Note to Self from the chat list's long-press menu sticks across a relaunch. Before
     * the fix every runtime build re-seeded the row, so it came back on the next launch (the pre-fix red). Absence is
     * asserted only after the relaunch's runtime — and so its seed — has finished building ([Messaging.get] returns
     * once the build is done), never as a node merely missing at some arbitrary moment.
     */
    @Test
    fun aNoteToSelfDeletedFromTheChatListStaysDeletedAfterARelaunch() {
        val deleteLabel = targetContext().getString(R.string.chat_list_delete)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            compose.awaitNode(noteToSelf)
            val row = checkNotNull(selfRow()) { "no kind-self row in msgr.db: ${storedConversations()}" }
            compose.onNode(chatRow(row.id)).performTouchInput { longClick() }
            compose.awaitNode(hasText(deleteLabel) and hasClickAction())
            compose.onNode(hasText(deleteLabel) and hasClickAction()).performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { selfRow() == null }
            compose.awaitNoNode(noteToSelf)
        }

        closeMsgrDb()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            // The completion signal: the runtime for the reopened msgr.db is built (seed included) when this returns.
            val runtime = runBlocking { Messaging.get(targetContext()) }
            assertNotNull("no messaging runtime, so the seed never ran", runtime)
            val selfRows = storedConversations().filter { it.kind == ConversationKind.Self }
            assertEquals("kind-self rows after the relaunch: $selfRows", 0, selfRows.size)
            compose.waitForIdle()
            compose.onNode(noteToSelf).assertDoesNotExist()
        }
    }

    /**
     * The DAO rules behind the row: one per account however often it is seeded; a peerless kind-self row (as a restore
     * may leave) is adopted rather than duplicated; the own aci's direct lookup is Note to Self; and an empty seeded row
     * never makes msgr.db look non-empty to a restore.
     */
    @Test
    fun theSelfRowIsSeededOnceAdoptsAPeerlessOneAndIsTheOwnAcisDirectConversation() = runBlocking {
        val dao = conversationDao()
        withContext(MsgrDb.dispatcher) {
            assertTrue("fresh msgr.db is empty", dao.isEmptyNow())
            val first = dao.selfConversationNow(SERVED_ACI)
            val second = dao.selfConversationNow(SERVED_ACI)
            assertEquals("a second seed returns the first row", first.id, second.id)
            assertTrue("a seeded, empty Note to Self still counts as empty for a restore", dao.isEmptyNow())
            assertEquals("the own aci's direct conversation", first.id, dao.findDirectNow(SERVED_ACI)?.id)
            assertEquals("direct lookup of another aci", null, dao.findDirectNow(ConversationFixture.MARA_ACI))
        }
        assertEquals("kind-self rows", 1, storedConversations().count { it.kind == ConversationKind.Self })
    }

    @Test
    fun aPeerlessSelfRowIsAdoptedRatherThanDuplicated() = runBlocking {
        seedConversations(ConversationRow(id = "restored-note", kind = ConversationKind.Self, pinned = true))
        val dao = conversationDao()
        val adopted = withContext(MsgrDb.dispatcher) { dao.selfConversationNow(SERVED_ACI) }
        assertEquals("adopted row", "restored-note", adopted.id)
        assertEquals("adopted row's peer", SERVED_ACI, adopted.peerAci)
        assertEquals("kind-self rows", 1, storedConversations().count { it.kind == ConversationKind.Self })
    }

    /**
     * MSGR-11.88-ANDROID, the marker behind a deletion that sticks: deleting Note to Self records its aci (another
     * chat's deletion records nothing); the runtime's seed then creates nothing; an explicit selfConversationNow
     * recreates the row and clears the marker, after which the seed returns that row again.
     */
    @Test
    fun deletingNoteToSelfStopsTheSeedUntilItIsExplicitlyRecreated() = runBlocking {
        seedConversations(ConversationRow(id = "mara", peerAci = ConversationFixture.MARA_ACI, title = "Mara"))
        val dao = conversationDao()
        val first = withContext(MsgrDb.dispatcher) { checkNotNull(dao.seedSelfConversationNow(SERVED_ACI)) }
        dao.delete("mara")
        assertEquals("marker after deleting another chat", null, storedSetting(SettingKeys.NOTE_TO_SELF_DELETED))
        dao.delete(first.id)
        val marker = storedSetting(SettingKeys.NOTE_TO_SELF_DELETED)
        assertEquals("marker after deleting Note to Self", SERVED_ACI, marker)

        val seeded = withContext(MsgrDb.dispatcher) { dao.seedSelfConversationNow(SERVED_ACI) }
        assertEquals("the seed after a deletion", null, seeded)
        assertEquals("kind-self rows after the seed", null, selfRow())

        val recreated = withContext(MsgrDb.dispatcher) { dao.selfConversationNow(SERVED_ACI) }
        assertEquals("recreated row's kind", ConversationKind.Self, recreated.kind)
        assertEquals("marker after an explicit recreate", "", storedSetting(SettingKeys.NOTE_TO_SELF_DELETED))
        val reseeded = withContext(MsgrDb.dispatcher) { dao.seedSelfConversationNow(SERVED_ACI) }
        assertEquals("the seed after the recreate", recreated.id, reseeded?.id)
    }

    /** MSGR-11.88-ANDROID: a peerless kind-self row (as a restore may leave) is still adopted while the marker is set. */
    @Test
    fun theSeedStillAdoptsAPeerlessRowAfterADeletion() = runBlocking {
        val dao = conversationDao()
        val first = withContext(MsgrDb.dispatcher) { checkNotNull(dao.seedSelfConversationNow(SERVED_ACI)) }
        dao.delete(first.id)
        seedConversations(ConversationRow(id = "restored-note", kind = ConversationKind.Self, pinned = true))
        val adopted = withContext(MsgrDb.dispatcher) { dao.seedSelfConversationNow(SERVED_ACI) }
        assertEquals("adopted row", "restored-note", adopted?.id)
        assertEquals("adopted row's peer", SERVED_ACI, adopted?.peerAci)
    }

    /**
     * MSGR-11.88-ANDROID: after a deletion, a message filed under the own aci — a sibling's sentSync, or opening the own
     * account from New message, both through MessageDao.directConversation — recreates Note to Self, never a direct row
     * whose peer is the own aci.
     */
    @Test
    fun theOwnAcisConversationAfterADeletionIsARecreatedNoteToSelf() = runBlocking {
        val dao = conversationDao()
        val messages = MsgrDb.get(targetContext()).messages
        val first = withContext(MsgrDb.dispatcher) { checkNotNull(dao.seedSelfConversationNow(SERVED_ACI)) }
        dao.delete(first.id)
        val landed = withContext(MsgrDb.dispatcher) {
            messages.directConversation(SERVED_ACI, System.currentTimeMillis(), request = false)
        }
        assertEquals("the own aci's conversation kind", ConversationKind.Self, landed.kind)
        assertFalse("Note to Self is never a request: $landed", landed.request)
        assertEquals("marker once recreated", "", storedSetting(SettingKeys.NOTE_TO_SELF_DELETED))
        val ownRows = storedConversations().filter { it.peerAci == SERVED_ACI }
        val ownKinds = ownRows.map { it.kind }
        assertEquals("rows with the own aci as peer: $ownRows", listOf(ConversationKind.Self), ownKinds)
        val opened = dao.createOrOpenDirect(SERVED_ACI)
        assertEquals("New message on the own aci opens the same row", landed.id, opened)
    }

    /** msgr.db's settings row [key] through SettingsDao's own Flow, or null while there is none. */
    private fun storedSetting(key: String): String? = runBlocking {
        MsgrDb.get(targetContext()).settings.values.first()[key]
    }

    private companion object {
        const val MESSAGE_LIMIT = 50
    }
}
