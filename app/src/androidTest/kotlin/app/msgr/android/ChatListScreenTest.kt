package app.msgr.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onChildAt
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.DiscoveredRecord
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress

/**
 * The chat list (MSGR-3.5-ANDROID) on a registered device over a real, freshly created msgr.db: rows are seeded
 * through ConversationDao before launch, and every assertion waits on the node it needs, never on a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ChatListScreenTest {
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
            title = "Mara Okafor",
            unreadCount = 2,
            previewKind = "text",
            previewText = "Call me when you're free",
            lastMessageAt = now,
        )
    private val dad =
        ConversationRow(
            id = "dad",
            title = "Dad",
            folder = "Family",
            previewKind = "text",
            previewText = "Ask Tamara about Sunday",
            lastMessageAt = now - HOUR_MS,
        )
    private val jonas =
        ConversationRow(id = "jonas", title = "Jonas Reyes", previewKind = "missed_call", lastMessageAt = now - 2 * HOUR_MS)
    private val tenants =
        ConversationRow(
            id = "tenants",
            kind = ConversationKind.Group,
            title = "Tenants Union",
            unreadCount = 1,
            previewKind = "text",
            previewText = "Bring the sign-in sheet",
            previewMeta = """{"mention":true}""",
            lastMessageAt = now - 3 * HOUR_MS,
        )

    private fun tab(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

    private fun launch(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            block()
        }
    }

    @Test
    fun titleSearchChipsTabsAndAFortyFourDpNewMessageFabExist() {
        seedConversations(mara)
        launch {
            compose.awaitNode(chatRow("mara"))
            compose.onNode(heading("Chats")).assertIsDisplayed()
            compose.awaitNode(hasText("Search on this device"))
            // Work and Family come from the folders table, so wait for that query too.
            compose.awaitNode(tab("Work"))
            listOf("All", "Work", "Family", "Unread").forEach { compose.onNode(tab(it)).assertIsDisplayed() }
            listOf("Chats", "Calls", "Stories", "Settings").forEach { compose.onNode(tab(it)).assertIsDisplayed() }
            compose
                .onNode(hasContentDescription("New message"))
                .assertIsDisplayed()
                .assertWidthIsAtLeast(44.dp)
                .assertHeightIsAtLeast(44.dp)
            // Folder chips scroll horizontally on compact emulator viewports. MSGR-3.14-ANDROID: the row ends in the
            // "Edit folders" pencil, no longer 3.5's "New folder" plus.
            compose
                .onNode(hasContentDescription("Edit folders"))
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(44.dp)
                .assertHeightIsAtLeast(44.dp)
            compose.onNode(hasContentDescription("New folder")).assertDoesNotExist()
            listOf("Camera", "More options").forEach {
                compose.onNode(hasContentDescription(it)).assertIsDisplayed()
            }
        }
    }

    @Test
    fun anUnreadBadgeShowsTheCountAndAnOlderPinnedRowComesFirst() {
        val note =
            ConversationRow(
                id = "note",
                kind = ConversationKind.Self,
                pinned = true,
                previewKind = "file",
                previewMeta = """{"fileName":"Boarding pass.pdf"}""",
                lastMessageAt = now - 48 * HOUR_MS,
            )
        seedConversations(mara, note)
        launch {
            compose.awaitNode(chatRow("mara"))
            // TalkBack reads the badge's label, not the bare number (MSGR-11.7-ANDROID).
            compose.onNode(hasContentDescription("2 unread messages"), useUnmergedTree = true).assertIsDisplayed()
            // The label joins the merged row; the row still carries its title.
            compose.onNode(chatRow("mara")).assert(hasText("Mara Okafor"))
            val first = compose.onNode(hasTestTag(ChatListTags.LIST)).onChildAt(0)
            first.assert(chatRow("note"))
            first.assert(hasText("Pinned"))
            first.assert(hasText("Note to Self"))
        }
    }

    /**
     * MSGR-2.6-ANDROID AC4: the verified mark (since MSGR-30.2-ANDROID the badge on the avatar, under the same tag) is
     * drawn only for a peer whose safety number the user verified — derived from msgr.db's identities table — and never for one merely known; the verified row proves the
     * absence is not vacuous.
     */
    @Test
    fun onlyAVerifiedPeerGetsTheCheckBadge() {
        val verifiedAci = "00000000-0000-4000-8000-0000000000b0"
        val unverifiedAci = "00000000-0000-4000-8000-0000000000d0"
        seedConversations(mara.copy(peerAci = verifiedAci), dad.copy(peerAci = unverifiedAci))
        runBlocking {
            MsgrDb.get(targetContext()).withStore { store ->
                val key = IdentityKeyPair.generate().publicKey
                store.saveIdentity(SignalProtocolAddress(verifiedAci, 1), key)
                store.saveIdentity(SignalProtocolAddress(unverifiedAci, 1), IdentityKeyPair.generate().publicKey)
                check(store.setVerified(verifiedAci, key.serialize(), true)) { "could not verify mara's key" }
            }
        }
        launch {
            compose.awaitNode(chatRow("mara"))
            compose.awaitNode(chatRow("dad"))
            compose.onNode(hasTestTag(ChatListTags.verifiedBadge("mara")), useUnmergedTree = true).assertIsDisplayed()
            compose.onNode(hasTestTag(ChatListTags.verifiedBadge("dad")), useUnmergedTree = true).assertDoesNotExist()
        }
    }

    /**
     * MSGR-2.11-ANDROID AC1/AC2: a peer known only through the address book (no profile name, no username) is listed by
     * their contact name, written by the discovery batch and retitled through ProfileDao — not by the aci or number —
     * and the conversation opened from that row carries the same name in its header (one title, every surface).
     * Text presence only: no layout changes here, so no geometry is measured.
     */
    @Test
    fun aContactKnownOnlyByTheirAddressBookNameIsListedAndHeadedByIt() {
        val peer = "00000000-0000-4000-8000-0000000000e0"
        seedConversations(ConversationRow(id = "ada", peerAci = peer, title = peer, lastMessageAt = now))
        runBlocking {
            MsgrDb.get(targetContext()).profiles.recordDiscoveredAsync(
                listOf(DiscoveredRecord(peer, "+15555550100", "Ada Lovelace")),
            )
        }
        launch {
            compose.awaitNode(chatRow("ada") and hasText("Ada Lovelace"))
            compose.onNode(chatRow("ada")).assert(!hasText(peer)).assert(!hasText("+15555550100"))

            compose.onNode(chatRow("ada")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.awaitNode(heading("Ada Lovelace"))
            compose.onNode(heading(peer)).assertDoesNotExist()
        }
    }

    @Test
    fun aMentionBadgeIsAnnouncedAsAMention() {
        seedConversations(tenants)
        launch {
            compose.awaitNode(chatRow("tenants"))
            compose.onNode(hasContentDescription("You were mentioned"), useUnmergedTree = true).assertIsDisplayed()
            compose.onNode(chatRow("tenants")).assert(hasText("Tenants Union"))
        }
    }

    @Test
    fun theUnreadChipHidesReadRowsAndSearchKeepsOnlyMatches() {
        seedConversations(mara, dad, jonas, tenants)
        launch {
            compose.awaitNode(chatRow("jonas"))
            compose.onNode(tab("Unread")).performClick()
            compose.awaitNoNode(chatRow("dad"))
            compose.awaitNoNode(chatRow("jonas"))
            compose.onNode(chatRow("mara")).assertIsDisplayed()
            compose.onNode(chatRow("tenants")).assertIsDisplayed()

            compose.onNode(tab("All")).performClick()
            compose.awaitNode(chatRow("jonas"))
            compose.onNode(hasTestTag(ChatListTags.SEARCH_FIELD)).performTextInput("mara")
            // "mara" matches Mara Okafor's title and "Ask Tamara" in Dad's preview, case-insensitively.
            compose.awaitNoNode(chatRow("jonas"))
            compose.awaitNoNode(chatRow("tenants"))
            compose.onNode(chatRow("mara")).assertIsDisplayed()
            compose.onNode(chatRow("dad")).assertIsDisplayed()
        }
    }

    @Test
    fun oneRequestShowsTheRequestBanner() {
        val stranger = ConversationRow(id = "stranger", title = "Unknown", request = true, lastMessageAt = now)
        seedConversations(mara, stranger)
        launch {
            compose.awaitNode(hasText("1 message request"))
            compose.onNode(hasText("Accept, block or report before they see anything")).assertIsDisplayed()
            // A request waits in the banner, never in the list itself.
            compose.onNode(chatRow("mara")).assertIsDisplayed()
            assertTrue(
                "the request row was listed",
                compose.onAllNodes(chatRow("stranger")).fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun noRequestsShowNoRequestBanner() {
        seedConversations(mara)
        launch {
            // Same query as the banner: once the row is shown, the banner has had its chance to render.
            compose.awaitNode(chatRow("mara"))
            compose.awaitNoNode(hasText("message request", substring = true))
            compose.awaitNoNode(hasText("Accept, block or report before they see anything"))
        }
    }

    @Test
    fun anEmptyDatabaseShowsNoChatsYet() {
        // Open (create, key, migrate) the fresh msgr.db before launch, as every seeded test here does, and prove it
        // empty: otherwise its first open races the launch's background store work inside the UI wait, and on a
        // loaded CI emulator the empty state missed its 10 s window although the database was empty all along.
        assertTrue("the fresh msgr.db is not empty", storedConversations().isEmpty())
        launch {
            // MSGR-3.20-ANDROID: a registered account's chat list seeds its pinned Note to Self; once the user deletes
            // it, nothing is left and the empty state shows.
            compose.awaitNode(hasText("Note to Self"))
            val note = storedConversations().single { it.kind == ConversationKind.Self }
            runBlocking { conversationDao().delete(note.id) }
            compose.awaitNode(hasText("No chats yet"))
        }
    }

    @Test
    fun pinningFromTheLongPressMenuMovesTheRowFirst() {
        seedConversations(mara, dad)
        launch {
            compose.awaitNode(chatRow("dad"))
            compose.onNode(chatRow("dad")).performTouchInput { longClick() }
            compose.awaitNode(hasText("Pin") and hasClickAction())
            compose.onNode(hasText("Pin") and hasClickAction()).performClick()
            // The write goes to msgr.db; the row moves only when the DAO's Flow re-emits.
            // A frame without the list (it re-renders off the Flow) is "not yet", never a thrown assertExists.
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose.onAllNodes(hasTestTag(ChatListTags.LIST)).fetchSemanticsNodes().isNotEmpty() &&
                    compose
                        .onNode(hasTestTag(ChatListTags.LIST))
                        .onChildAt(0)
                        .fetchSemanticsNode()
                        .config
                        .getOrNull(SemanticsProperties.TestTag) == ChatListTags.row("dad")
            }
            compose.onNode(chatRow("dad")).assert(hasText("Pinned"))
            assertTrue("dad not pinned in msgr.db", storedConversations().single { it.id == "dad" }.pinned)
        }
    }

    @Test
    fun aDebugBuildOpensADirectConversationFromAnAci() {
        // Another account's aci: the own one (SERVED_ACI) opens Note to Self since MSGR-3.20-ANDROID.
        val peer = "00000000-0000-4000-8000-0000000000e1"
        launch {
            compose.onNode(hasContentDescription("New message")).performClick()
            compose.awaitNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))
            compose.onNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD)).performTextInput(peer)
            compose.onNode(hasText("Start chat") and hasClickAction()).performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedConversations().any { it.peerAci == peer } }
            // The conversation screen is a stub, so the proof is the stored direct row, the sheet closing and the
            // conversation destination composing (a navigate() made off the main thread never gets there).
            compose.awaitNoNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))
            compose.awaitNode(hasTestTag(ChatListTags.CONVERSATION))
            compose.waitForIdle()
            val row = storedConversations().single { it.peerAci == peer }
            assertTrue("created row is not direct: ${row.kind}", row.kind == ConversationKind.Direct)
        }
    }
}
