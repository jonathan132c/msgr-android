package app.msgr.android

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-5.4-ANDROID AC4: a received view-once photo, downloaded from a fake object store by the real downloader into
 * the real encrypted attachment store, reads "View-once photo"; tapping it opens the full-screen viewer with
 * FLAG_SECURE on the window; closing it leaves no file under filesDir/attachments and the row reads "Photo viewed".
 */
@RunWith(AndroidJUnit4::class)
class ViewOnceViewerTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(compose)

    private fun setState(
        id: String,
        index: Int,
        state: AttachmentState,
    ) = runBlocking {
        withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).messages.setAttachmentState(id, index, state) }
    }

    /** Stores a received view-once photo in the fixture conversation and downloads it through a fake server. */
    private fun receiveViewOncePhoto() {
        val sealed = SealedAttachment.of(testAsset(GPS_TAGGED_ASSET), "00000000-0000-4000-8000-0000000000f1", viewOnce = true)
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val row =
            MessageRow(
                id = MESSAGE_ID,
                conversationId = "mara",
                senderAci = ConversationFixture.MARA_ACI,
                sentAt = ConversationFixture.at(14, 10),
                receivedAt = ConversationFixture.at(14, 10),
                status = MessageStatus.Read,
                kind = MessageKind.ViewOnce,
                attachments = listOf(StoredAttachment(0, sealed.pointer, AttachmentState.Pending)),
            )
        runBlocking {
            conversationDao().upsert(ConversationFixture.conversation())
            withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).messages.insertMessage(row, incoming = false) }
        }
        val store = EncryptedAttachmentStore(targetContext())
        val result = AttachmentDownloader(server, server, store.tempDir, store, ::setState).download(row)
        assertEquals("fake download", mapOf(0 to AttachmentState.Ready), result)
        assertEquals("stored photo", listOf("$MESSAGE_ID/0"), attachmentFiles())
    }

    @Test
    fun aViewOncePhotoOpensUnderFlagSecureAndIsGoneOnceClosed() {
        receiveViewOncePhoto()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(chatRow("mara"))
            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasText("View-once photo"))

            compose.onNode(hasText("View-once photo")).performClick()

            compose.awaitNode(hasTestTag(ConversationTags.VIEW_ONCE_VIEWER))
            // The decrypted photo on screen also proves the runtime that will delete it is up.
            compose.awaitNode(hasContentDescription("Photo"))
            var secure = false
            scenario.onActivity { secure = it.isWindowSecure() }
            assertEquals("view-once viewer: FLAG_SECURE", true, secure)

            compose.onNode(hasContentDescription("Close photo")).performClick()

            compose.awaitNode(hasText("Photo viewed"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { attachmentFiles().isEmpty() }
            assertEquals("files under filesDir/attachments", emptyList<String>(), attachmentFiles())
            compose.onNode(hasTestTag(ConversationTags.VIEW_ONCE_VIEWER)).assertDoesNotExist()
            compose.onNode(hasText("View-once photo")).assertDoesNotExist()
        }
    }

    /** Review fix: a teardown with the viewer open (here a rotation-style recreate) consumes the photo too. */
    @Test
    fun recreatingTheActivityWithTheViewerOpenConsumesThePhoto() {
        receiveViewOncePhoto()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(chatRow("mara"))
            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasText("View-once photo"))
            compose.onNode(hasText("View-once photo")).performClick()
            compose.awaitNode(hasContentDescription("Photo"))

            scenario.recreate()

            compose.waitUntil(ASYNC_TIMEOUT_MS) { attachmentFiles().isEmpty() }
            assertEquals("files under filesDir/attachments", emptyList<String>(), attachmentFiles())
            compose.awaitNode(hasText("Photo viewed"))
            compose.onNode(hasText("View-once photo")).assertDoesNotExist()
        }
    }

    private companion object {
        const val MESSAGE_ID = "m-view-once"
    }
}
