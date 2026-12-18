package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.screenshots.RequirementDirection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap

/**
 * MSGR-33.9-ANDROID AC4 and AC9 (route halves): the production ConversationRoute over a real msgr.db, Mara's direct
 * chat with three stored texts. While she requires blocking and this phone's block_screenshots is off the route draws
 * the lock card and NO message text node and no composer — a row stored meanwhile has no node either — and its button
 * writes block_screenshots = true to msgr.db, after which every body, the late row and the composer show and the card
 * is gone. A chat that does not require blocking is open whatever the setting says. A lock report stored in msgr.db
 * raises the banner above the composer; a newer unlock from that device drops it, and another device's lock keeps it.
 */
@RunWith(AndroidJUnit4::class)
class ConversationScreenshotRouteTest {
    private val compose = createComposeRule()

    private val routes = ConcurrentHashMap<String, MockResponse>()

    // Every outward request (a lock sent on open, the discoverability reconcile) lands on this local relay's 404s.
    private val server = TlsRegistrationServer(routes)

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(server)
            .around(compose)

    @Before
    fun seed() {
        runBlocking {
            val mara = ConversationRow(id = ID, kind = ConversationKind.Direct, peerAci = PEER, title = "Mara")
            conversationDao().upsert(mara)
            BODIES.forEachIndexed { i, body -> insert("m$i", body, i) }
        }
    }

    private fun db(): MsgrDb = MsgrDb.get(targetContext())

    private suspend fun insert(
        id: String,
        body: String,
        minute: Int,
    ) = withContext(MsgrDb.dispatcher) {
        val row =
            MessageRow(
                id = id,
                conversationId = ID,
                senderAci = PEER,
                sentAt = T0 + minute * MINUTE_MS,
                body = body,
                status = MessageStatus.Read,
            )
        check(db().messages.insertMessage(row, incoming = false)) { "seeding $id was refused" }
    }

    private fun givenRequirement(
        required: Boolean,
        blockScreenshots: Boolean,
    ) = runBlocking {
        withContext(MsgrDb.dispatcher) {
            db().screenshots.applyRequirement(PEER, RequirementDirection.Theirs, required, T0)
        }
        db().privacy.setBlockScreenshots(blockScreenshots)
    }

    private fun open() {
        compose.setContent {
            MsgrTheme { ConversationRoute(ID, ProcessLifecycleOwner.get().lifecycle, onBack = {}) }
        }
    }

    private fun textShown(text: String): Boolean = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun nodes(tag: String): Int = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    @Test
    fun aLockedChatDrawsOnlyTheCardAndItsButtonUnlocksItForGood() {
        givenRequirement(required = true, blockScreenshots = false)
        open()

        compose.awaitNode(hasTestTag(ConversationTags.SCREENSHOT_LOCK_CARD))
        BODIES.forEach { assertTrue("'$it' is on screen while locked", !textShown(it)) }
        assertEquals("composer while locked", 0, nodes(ConversationTags.COMPOSER_FIELD))
        runBlocking { insert("late", LATE, minute = 9) }
        compose.waitForIdle()
        assertTrue("a row stored while locked drew '$LATE'", !textShown(LATE))

        compose.onNodeWithTag(ConversationTags.SCREENSHOT_LOCK_BUTTON).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { runBlocking { db().privacy.privacy.first().blockScreenshots } }

        compose.awaitNode(hasText(BODIES.first()))
        (BODIES + LATE).forEach { compose.awaitNode(hasText(it)) }
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
        assertEquals("lock card after unlocking", 0, nodes(ConversationTags.SCREENSHOT_LOCK_CARD))
    }

    @Test
    fun aChatThatDoesNotRequireBlockingIsOpenWhateverTheSettingSays() {
        givenRequirement(required = false, blockScreenshots = false)
        open()

        compose.awaitNode(hasText(BODIES.first()))
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
        assertEquals("lock card in an unrequired chat", 0, nodes(ConversationTags.SCREENSHOT_LOCK_CARD))
    }

    @Test
    fun theBannerFollowsThePeersLockReportsPerDeviceAndTheComposerStays() {
        givenRequirement(required = false, blockScreenshots = true)
        open()
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
        val store = db().screenshots

        runBlocking { withContext(MsgrDb.dispatcher) { store.applyLockReport(PEER, 1, true, T0 + 1) } }
        compose.awaitNode(hasTestTag(ConversationTags.SCREENSHOT_BANNER))
        compose.awaitNode(hasText("Mara can't read this chat until they turn on Block screenshots."))
        assertEquals("composer while the banner shows", 1, nodes(ConversationTags.COMPOSER_FIELD))

        runBlocking { withContext(MsgrDb.dispatcher) { store.applyLockReport(PEER, 1, false, T0 + 2) } }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { nodes(ConversationTags.SCREENSHOT_BANNER) == 0 }

        runBlocking { withContext(MsgrDb.dispatcher) { store.applyLockReport(PEER, 2, true, T0 + 3) } }
        compose.awaitNode(hasTestTag(ConversationTags.SCREENSHOT_BANNER))
        runBlocking { withContext(MsgrDb.dispatcher) { store.applyLockReport(PEER, 1, false, T0 + 4) } }
        compose.waitForIdle()
        val banners = nodes(ConversationTags.SCREENSHOT_BANNER)
        assertEquals("banner after device 1's newer unlock while device 2 is locked", 1, banners)
    }

    private companion object {
        const val ID = "c-mara"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val T0 = 1_700_000_000_000L
        const val MINUTE_MS = 60_000L
        const val LATE = "arrived while locked"
        val BODIES = listOf("meet at nine", "bring the minutes", "see you there")
    }
}
