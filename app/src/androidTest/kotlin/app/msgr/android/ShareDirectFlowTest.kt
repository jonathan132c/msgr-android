package app.msgr.android

import android.content.Intent
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.share.PendingShare
import app.msgr.android.share.ShareShortcuts
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.share.ShareTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * MSGR-28.2-ANDROID, the tap half of AC1 and the route half of AC2: the exact intent the system sends for a tap on a
 * direct-share target (ACTION_SEND + the content + EXTRA_SHORTCUT_ID, resolved through the production manifest) is
 * delivered to MainActivity, and everything after it is production code — PendingShare, the shell's direct route,
 * the conversation's ReceiveShare, the encrypted send — over a recording TLS relay.
 *
 * - shared text lands in Mara's composer and a photo in her attachment preview, with the picker never shown; Send
 *   delivers an ordinary Signal message / encrypted attachment the peer decrypts;
 * - persistence and transmission are checked apart (as SharePlaintextLeakTest does): no file added or changed holds
 *   the shared text or photo outside the encrypted stores, and no relay request carries it in plaintext;
 * - a shortcut id naming a blocked or unknown chat is refused: the picker shows and nothing is chosen;
 * - the driven check: a published shortcut tapped in the REAL system share sheet's suggestion row, skipped by name
 *   when the system does not draw that row on this image (the attended step is in docs/manual-tests.md).
 */
@RunWith(AndroidJUnit4::class)
class ShareDirectFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val photo = GalleryPhotoRule(testAsset(GPS_TAGGED_ASSET))
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(InAppBannerRule())
            .around(FreshShareRule())
            .around(FreshShareShortcutsRule())
            .around(photo)
            .around(compose)

    @Test
    fun aDirectShareOfTextLandsInThatComposerWithoutThePickerAndSendsEncrypted() {
        seedMara()
        val shared = uniqueText("direct-share-marker")
        val before = storageSnapshot()
        ActivityScenario.launch<MainActivity>(directShareIntent(MARA, text = shared)).use {
            awaitWithoutPicker { compose.composerText() == shared }
            relay.mailbox.awaitSharePreKeyRefresh()

            compose.onNode(hasContentDescription(send()) and hasClickAction()).performClick()
            compose.waitUntil(SEND_TIMEOUT_MS) {
                relay.opened().any { it is Content.Text && it.body == shared } && sentRow() != null
            }

            val texts = relay.opened().filterIsInstance<Content.Text>().filter { it.body == shared }
            assertEquals("messages the peer decrypted to the shared text", 1, texts.size)
            assertNoPlaintextOnDisk(before, mapOf("shared text" to shared.toByteArray()))
            assertNoPlaintextOnTheWire(mapOf("shared text" to shared.toByteArray()), text = shared)
            assertNull("share left waiting", PendingShare.share.value)
        }
    }

    @Test
    fun aDirectShareOfAPhotoOpensThatAttachmentSheetWithoutThePickerAndSendsEncrypted() {
        seedMara()
        val original = testAsset(GPS_TAGGED_ASSET)
        val before = storageSnapshot()
        ActivityScenario.launch<MainActivity>(directShareIntent(MARA, image = photo.uri)).use {
            val inSheet = hasAnyAncestor(hasTestTag(ConversationTags.PICKED_SHEET))
            val photoLabel = targetContext().getString(R.string.conversation_photo)
            awaitWithoutPicker { exists(hasContentDescription(photoLabel) and inSheet) }
            assertEquals("composer text with a shared photo", "", compose.composerText().orEmpty())
            relay.mailbox.awaitSharePreKeyRefresh()

            compose.onNode(hasText(send()) and hasClickAction() and inSheet).performClick()
            compose.waitUntil(SEND_TIMEOUT_MS) { relay.opened().any { it is Content.Attachment } && sentRow() != null }

            val pointer = relay.opened().filterIsInstance<Content.Attachment>().single().attachments.single()
            val blob = checkNotNull(relay.blobs[pointer.attachmentId]) { "no blob uploaded for the pointer" }
            assertFalse("the uploaded blob is a plaintext JPEG", blob.isJpeg())
            val delivered = openBlob(blob, pointer)
            assertTrue("the peer's decrypted attachment is not a JPEG", delivered.isJpeg())
            val markers = mapOf("original photo" to probeOf(original), "re-encoded photo" to probeOf(delivered))
            assertNoPlaintextOnDisk(before, markers)
            assertNoPlaintextOnTheWire(markers)
            val stored = File(targetContext().filesDir, "attachments/${checkNotNull(sentRow()).id}/0")
            assertTrue("the photo is not in the encrypted store at $stored", stored.isFile)
            assertFalse("the stored photo is a plaintext JPEG", stored.startsLikeJpeg())
        }
    }

    @Test
    fun aShortcutIdNamingABlockedChatFallsBackToThePickerWithNothingChosen() {
        seedMara()
        seedConversations(ConversationRow(id = BLOCKED, peerAci = Peer().aci, title = "Blocked", blocked = true))
        assertRefusedToPicker(BLOCKED)
    }

    @Test
    fun aShortcutIdNamingNoChatFallsBackToThePickerWithNothingChosen() {
        seedMara()
        assertRefusedToPicker("c-deleted-since")
    }

    @Test
    fun aPublishedShortcutTappedInTheSystemShareSheetSharesStraightIntoThatChat() {
        seedConversations(
            ConversationRow(
                id = MARA,
                kind = ConversationKind.Direct,
                peerAci = mara.aci,
                title = "Mara Okafor",
                lastMessageAt = System.currentTimeMillis(),
            ),
        )
        ShareShortcuts.start(targetContext())
        awaitPublishedShortcuts(listOf(MARA))
        val shared = uniqueText("suggestion-row-marker")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shared)

        val chosen = ShareSheet.chooseDirect(send, "Mara Okafor")
        assumeTrue(
            "suggestion_row_not_drawn: the system share sheet showed no direct-share target for the published " +
                "shortcut on this image (seen: ${ShareSheet.seen}); attended step MSGR-28.2-ANDROID in manual-tests.md",
            chosen != null,
        )
        checkNotNull(chosen).use {
            awaitWithoutPicker { compose.composerText() == shared }
        }
    }

    /** Launches the direct share for [conversationId] and expects the refusal: the picker, nothing chosen, no chat. */
    private fun assertRefusedToPicker(conversationId: String) {
        ActivityScenario.launch<MainActivity>(directShareIntent(conversationId, text = uniqueText("refused"))).use {
            compose.awaitNode(hasTestTag(ShareTags.PICKER))
            compose.awaitNode(hasTestTag(ShareTags.row(MARA)))
            val waiting = checkNotNull(PendingShare.share.value) { "the refused share was dropped" }
            assertEquals("requested", conversationId, waiting.requestedConversationId)
            assertNull("chosen for a refused shortcut id", waiting.conversationId)
            assertFalse("a conversation opened", exists(hasTestTag(ConversationTags.COMPOSER_FIELD)))
        }
    }

    /**
     * Waits (bounded by [DIRECT_TIMEOUT_MS]: a cold launch, msgr.db open and navigation) until [arrived] holds, and
     * fails if the share picker was composed at any poll on the way — the right screen present AND the picker absent.
     */
    private fun awaitWithoutPicker(arrived: () -> Boolean) {
        var pickerSeen = false
        try {
            compose.waitUntil(DIRECT_TIMEOUT_MS) {
                pickerSeen = pickerSeen || exists(hasTestTag(ShareTags.PICKER))
                arrived()
            }
        } catch (timeout: ComposeTimeoutException) {
            val message = "the direct share never arrived in $DIRECT_TIMEOUT_MS ms (picker shown: $pickerSeen)"
            throw AssertionError(message, timeout)
        }
        assertFalse("the share picker showed on a direct share", pickerSeen || exists(hasTestTag(ShareTags.PICKER)))
        assertTrue("the conversation's composer", exists(hasTestTag(ConversationTags.COMPOSER_FIELD)))
    }

    private fun exists(node: SemanticsMatcher): Boolean = compose.onAllNodes(node).fetchSemanticsNodes().isNotEmpty()

    /** Persistence: no file the share added or changed holds a marker or begins like a JPEG. */
    private fun assertNoPlaintextOnDisk(
        before: Map<String, String>,
        markers: Map<String, ByteArray>,
    ) {
        val touched = storageSnapshot().filter { (path, hash) -> before[path] != hash }.keys.map(::File)
        assertTrue("the send touched no file at all", touched.isNotEmpty())
        val leaks =
            touched.flatMap { file ->
                markers.filterValues { file.holds(it) }.keys.map { "$it in $file" } +
                    listOfNotNull("plaintext JPEG at $file".takeIf { file.startsLikeJpeg() })
            }
        assertTrue("plaintext copies of the shared content on disk: $leaks", leaks.isEmpty())
    }

    /** Transmission: no request routed to the relay carries a marker's bytes, nor any received request its [text]. */
    private fun assertNoPlaintextOnTheWire(
        markers: Map<String, ByteArray>,
        text: String? = null,
    ) {
        val onTheWire = markers.mapValues { (_, probe) -> relay.carrying(probe) }.filterValues { it.isNotEmpty() }
        assertTrue("shared content on the relay in plaintext: $onTheWire", onTheWire.isEmpty())
        val received = text?.let { shared -> relay.mailbox.received.filter { shared in it } }.orEmpty()
        assertTrue("shared text in a relay request: $received", received.isEmpty())
    }

    /** The outgoing row once its send is over (no longer Sending), or null. */
    private fun sentRow(): MessageRow? = runBlocking {
        val db = msgrDb()
        withContext(MsgrDb.dispatcher) { db.messages.latestMessages(MARA, WINDOW) }
            .firstOrNull { it.senderAci == SERVED_ACI && it.status != MessageStatus.Sending }
            ?.also { check(it.status != MessageStatus.Failed) { "the shared message failed to send" } }
    }

    private fun send(): String = targetContext().getString(R.string.conversation_send)

    private fun seedMara() = seedDirectChat(MARA, mara, "Mara Okafor")

    private companion object {
        const val MARA = "c-mara"
        const val BLOCKED = "c-blocked"
        const val WINDOW = 20

        /** A first send builds a PQXDH session behind the text's typing send; a photo also re-encodes and uploads. */
        const val SEND_TIMEOUT_MS = 45_000L
        const val DIRECT_TIMEOUT_MS = 30_000L
    }
}
