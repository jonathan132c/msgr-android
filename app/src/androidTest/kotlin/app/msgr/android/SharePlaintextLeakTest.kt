package app.msgr.android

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
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.share.ShareTags
import app.msgr.core.content.Content
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * MSGR-28.3-ANDROID AC2: content shared into msgr is persisted and transmitted only through the encrypted stores and
 * envelopes. Each test snapshots every file under cacheDir, filesDir, externalCacheDir, getExternalFilesDir(null) and
 * msgr.db's databases directory, shares through the production manifest and MainActivity, picks the chat, sends, and
 * waits until the message left the outbox. Then every file the share added or changed is read raw: none may hold the
 * shared text, a slice of the original photo, a slice of the re-encoded photo the peer decrypted, or begin like a JPEG;
 * the photo must have landed in the encrypted attachment store (filesDir/attachments/<messageId>/0). The relay's
 * record is scanned for the same markers. Proven to bite: a temporary handoff mutant that copied the shared Uri into
 * cacheDir was red here (docs/evidence/msgr-28-3-android.md).
 */
@RunWith(AndroidJUnit4::class)
class SharePlaintextLeakTest {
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
            .around(photo)
            .around(compose)

    @Test
    fun aSharedPhotoLeavesNoPlaintextCopyAndIsStoredOnlyEncrypted() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        val before = storageSnapshot()
        val original = testAsset(GPS_TAGGED_ASSET)
        ActivityScenario.launch<MainActivity>(shareImageIntent(photo.uri)).use {
            pick()
            val inSheet = hasAnyAncestor(hasTestTag(ConversationTags.PICKED_SHEET))
            compose.awaitNode(hasContentDescription(targetContext().getString(R.string.conversation_photo)) and inSheet)
            val send = targetContext().getString(R.string.conversation_send)
            compose.onNode(hasText(send) and hasClickAction() and inSheet).performClick()

            compose.waitUntil(SEND_TIMEOUT_MS) { relay.opened().any { it is Content.Attachment } && sentRow() != null }
            val pointer = relay.opened().filterIsInstance<Content.Attachment>().single().attachments.single()
            val delivered = openBlob(checkNotNull(relay.blobs[pointer.attachmentId]), pointer)
            val row = checkNotNull(sentRow())

            val markers = mapOf("original photo" to probeOf(original), "re-encoded photo" to probeOf(delivered))
            assertNoPlaintext(before, markers)
            val stored = File(targetContext().filesDir, "attachments/${row.id}/0")
            assertTrue("the photo is not in the encrypted store at $stored", stored.isFile)
            assertTrue("the stored photo is a plaintext JPEG", !stored.startsLikeJpeg())
        }
    }

    @Test
    fun sharedTextLeavesNoPlaintextCopyOutsideTheEncryptedDatabase() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        val shared = uniqueText("share-leak-marker")
        val before = storageSnapshot()
        ActivityScenario.launch<MainActivity>(shareTextIntent(shared)).use {
            pick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { compose.composerText() == shared }
            val send = targetContext().getString(R.string.conversation_send)
            compose.onNode(hasContentDescription(send) and hasClickAction()).performClick()

            compose.waitUntil(SEND_TIMEOUT_MS) {
                relay.opened().any { it is Content.Text && it.body == shared } && sentRow() != null
            }

            assertNoPlaintext(before, mapOf("shared text" to shared.toByteArray()))
        }
    }

    /** No file added or changed since [before], nor any request on the relay, holds a marker or a plaintext JPEG. */
    private fun assertNoPlaintext(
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
        assertTrue("plaintext copies of the shared content: $leaks", leaks.isEmpty())
        val onTheWire = markers.mapValues { (_, probe) -> relay.carrying(probe) }.filterValues { it.isNotEmpty() }
        assertTrue("shared content on the relay in plaintext: $onTheWire", onTheWire.isEmpty())
    }

    private fun pick() {
        compose.awaitNode(hasTestTag(ShareTags.row(MARA)))
        // The launch's pre-key pool generation shares the protocol lock with the typing send shared text starts.
        relay.mailbox.awaitSharePreKeyRefresh()
        compose.onNode(hasTestTag(ShareTags.row(MARA))).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
    }

    /** The outgoing row once its send is over (no longer Sending), or null. */
    private fun sentRow(): MessageRow? = runBlocking {
        val db = msgrDb()
        withContext(MsgrDb.dispatcher) { db.messages.latestMessages(MARA, WINDOW) }
            .firstOrNull { it.senderAci == SERVED_ACI && it.status != MessageStatus.Sending }
            ?.also { check(it.status != MessageStatus.Failed) { "the shared message failed to send" } }
    }

    private companion object {
        const val MARA = "c-mara"
        const val WINDOW = 20
        const val SEND_TIMEOUT_MS = 30_000L
    }
}
