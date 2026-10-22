package app.msgr.android

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.ExpiryWorker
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
 * MSGR-5.8-ANDROID AC3, over the real route, msgr.db and encrypted store: the open image viewer goes away — and its
 * photo with it — when the message expires (the expiry job, on its own clock), is deleted, or the app locks; newer
 * messages pushing the photo out of the loaded window do NOT close it (the route confirms deletion in msgr.db, not by
 * window membership); and a view-once photo is never opened by the generic viewer, before or after it is consumed.
 */
@RunWith(AndroidJUnit4::class)
class ImageViewerLifecycleTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(AppLockRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(compose)

    private val thumbnail = hasContentDescription("Photo") and hasClickAction()
    private val viewer = hasTestTag(ConversationTags.IMAGE_VIEWER)

    /** Seeds [row] as a stored normal photo, before the activity starts. */
    private fun seedPhoto(row: MessageRow) {
        seedPhotoConversation(row)
        storePlaintext(row.id, testAsset(GPS_TAGGED_ASSET))
    }

    /** Opens the conversation and the viewer on its photo. */
    private fun openViewer() {
        compose.awaitNode(chatRow("mara"))
        compose.onNode(chatRow("mara")).performClick()
        compose.awaitNode(thumbnail)
        compose.onNode(thumbnail).performClick()
        compose.awaitNode(viewerImage)
    }

    private fun awaitViewerGone() = compose.awaitGone(viewer)

    private fun photoRow(expireAt: Long? = null): MessageRow {
        val pointer = storedPhotoPointer(PHOTO, PHOTO_SIZE)
        return receivedPhoto(PHOTO, pointer, AttachmentState.Ready, expireAt = expireAt)
    }

    @Test
    fun expiryRemovesTheOpenViewerAndItsPhoto() {
        // An hour out, so only the expiry pass run below — never the app's own runner — can remove it.
        val expireAt = System.currentTimeMillis() + HOUR_MS
        seedPhoto(photoRow(expireAt))
        ActivityScenario.launch(MainActivity::class.java).use {
            openViewer()

            runBlocking {
                withContext(MsgrDb.dispatcher) {
                    val store = EncryptedAttachmentStore(targetContext())
                    val worker =
                        ExpiryWorker(
                            messages = MsgrDb.get(targetContext()).messages,
                            selfAci = SERVED_ACI,
                            clock = { expireAt + 1 },
                            deleteFiles = { row -> store.deleteMessage(row.id) },
                        )
                    worker.runOnce()
                }
            }

            awaitViewerGone()
            assertEquals("stored row after expiry", null, storedMessage(PHOTO))
            assertEquals("files after expiry", emptyList<String>(), attachmentFiles())
            compose.onNode(viewerImage).assertDoesNotExist()
            compose.onNode(thumbnail).assertDoesNotExist()
        }
    }

    @Test
    fun deletingTheMessageRemovesTheOpenViewer() {
        seedPhoto(photoRow())
        ActivityScenario.launch(MainActivity::class.java).use {
            openViewer()

            runBlocking {
                withContext(MsgrDb.dispatcher) {
                    EncryptedAttachmentStore(targetContext()).deleteMessage(PHOTO)
                    MsgrDb.get(targetContext()).messages.deleteMessages(listOf(PHOTO))
                }
            }

            awaitViewerGone()
            assertEquals("stored row after deletion", null, storedMessage(PHOTO))
            compose.onNode(thumbnail).assertDoesNotExist()
        }
    }

    /** Inserts messages newer than the photo, past every window the screen can have loaded so far. */
    private fun pushThePhotoOutOfTheWindow() {
        // One or two MESSAGE_PAGEs of 100: NEWER_COUNT is past both.
        val newer =
            List(NEWER_COUNT) { i ->
                MessageRow(
                    id = "n$i",
                    conversationId = "mara",
                    senderAci = ConversationFixture.MARA_ACI,
                    sentAt = ConversationFixture.at(15, 0) + i * 1_000L,
                    body = "Newer $i",
                    status = MessageStatus.Read,
                )
            }
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                val messages = MsgrDb.get(targetContext()).messages
                newer.forEach { check(messages.insertMessage(it, incoming = false)) { "seeding ${it.id} was refused" } }
            }
        }
        // The list under the viewer re-read the window: the newest row is composed.
        compose.awaitNode(hasTestTag(ConversationTags.message("n${NEWER_COUNT - 1}")))
        compose.waitForIdle()
    }

    @Test
    fun newerMessagesPushingThePhotoOutOfTheLoadedWindowKeepTheViewerOpen() {
        seedPhoto(photoRow())
        ActivityScenario.launch(MainActivity::class.java).use {
            openViewer()

            pushThePhotoOutOfTheWindow()

            compose.onNode(viewerImage).assertExists()
            assertEquals("stored state", AttachmentState.Ready, storedMessage(PHOTO)?.attachments?.single()?.state)
        }
    }

    /**
     * Review round 1: once the photo is outside the loaded window, deleting it leaves the window's rows structurally
     * equal, so a sync keyed on the window never re-ran and the viewer kept the deleted photo open. The viewer must
     * follow msgr.db's own writes instead.
     */
    @Test
    fun deletingAPhotoOutsideTheLoadedWindowRemovesTheOpenViewer() {
        seedPhoto(photoRow())
        ActivityScenario.launch(MainActivity::class.java).use {
            openViewer()
            pushThePhotoOutOfTheWindow()
            compose.onNode(viewerImage).assertExists()

            runBlocking {
                withContext(MsgrDb.dispatcher) {
                    EncryptedAttachmentStore(targetContext()).deleteMessage(PHOTO)
                    MsgrDb.get(targetContext()).messages.deleteMessages(listOf(PHOTO))
                }
            }

            awaitViewerGone()
            assertEquals("stored row after deletion", null, storedMessage(PHOTO))
            compose.onNode(viewerImage).assertDoesNotExist()
        }
    }

    @Test
    fun theAppLockRemovesTheViewerAndUnlockingDoesNotBringItBack() {
        seedPhoto(photoRow())
        ActivityScenario.launch(MainActivity::class.java).use {
            openViewer()

            AppLockController.lock.lockNow()

            compose.awaitNode(hasTestTag(PrivacyTags.LOCK_VIEW))
            awaitViewerGone()
            compose.onNode(hasTestTag(ConversationTags.ROOT)).assertDoesNotExist()

            AppLockController.lock.onAuthSucceeded()

            compose.awaitGone(hasTestTag(PrivacyTags.LOCK_VIEW))
            compose.waitForIdle()
            compose.onNode(viewer).assertDoesNotExist()
            // Locking only hides it: an ordinary photo is neither consumed nor deleted.
            assertEquals("stored state", AttachmentState.Ready, storedMessage(PHOTO)?.attachments?.single()?.state)
            assertEquals("files", listOf("$PHOTO/0"), attachmentFiles())
        }
    }

    @Test
    fun aViewOncePhotoNeverOpensInTheGenericViewerAndStaysConsumed() {
        receiveViewOncePhoto()
        val photo = testAsset(GPS_TAGGED_ASSET)
        seedPhotoConversation(receivedPhoto(PHOTO, storedPhotoPointer(PHOTO, photo.size.toLong()), AttachmentState.Ready, minute = 12))
        storePlaintext(PHOTO, photo)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            compose.onNode(chatRow("mara")).performClick()

            // Unconsumed: the view-once row opens the view-once viewer only.
            compose.awaitNode(hasText("View-once photo"))
            compose.onNode(hasText("View-once photo")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.VIEW_ONCE_VIEWER))
            compose.onNode(viewer).assertDoesNotExist()
            compose.onNode(hasContentDescription("Close photo")).performClick()

            // Consumed: deleted and Viewed, and tapping the row opens nothing at all.
            compose.awaitNode(hasText("Photo viewed"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { attachmentFiles() == listOf("$PHOTO/0") }
            compose.onNode(hasText("Photo viewed")).performClick()
            compose.waitForIdle()
            compose.onNode(viewer).assertDoesNotExist()
            compose.onNode(hasTestTag(ConversationTags.VIEW_ONCE_VIEWER)).assertDoesNotExist()

            // An ordinary photo still opens and closes in the generic viewer without touching the view-once state.
            compose.onNode(thumbnail).performClick()
            compose.awaitNode(viewerImage)
            compose.onNode(hasTestTag(ConversationTags.IMAGE_VIEWER_CLOSE)).performClick()
            awaitViewerGone()
            assertEquals("view-once state", AttachmentState.Viewed, storedMessage(VIEW_ONCE)?.attachments?.single()?.state)
            assertEquals("files", listOf("$PHOTO/0"), attachmentFiles())
        }
    }

    /** A received view-once photo, downloaded by the real downloader from a fake object store (ViewOnceViewerTest). */
    private fun receiveViewOncePhoto() {
        val sealed = SealedAttachment.of(testAsset(GPS_TAGGED_ASSET), VIEW_ONCE_ATTACHMENT, viewOnce = true)
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val row =
            MessageRow(
                id = VIEW_ONCE,
                conversationId = "mara",
                senderAci = ConversationFixture.MARA_ACI,
                sentAt = ConversationFixture.at(14, 10),
                receivedAt = ConversationFixture.at(14, 10),
                status = MessageStatus.Read,
                kind = MessageKind.ViewOnce,
                attachments = listOf(StoredAttachment(0, sealed.pointer, AttachmentState.Pending)),
            )
        seedPhotoConversation(row)
        val store = EncryptedAttachmentStore(targetContext())
        val setState = { id: String, index: Int, state: AttachmentState ->
            runBlocking {
                withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).messages.setAttachmentState(id, index, state) }
            }
            Unit
        }
        val result = AttachmentDownloader(server, server, store.tempDir, store, setState).download(row)
        assertEquals("fake download", mapOf(0 to AttachmentState.Ready), result)
    }

    private companion object {
        const val PHOTO = "m-photo"
        const val VIEW_ONCE = "m-view-once"
        const val VIEW_ONCE_ATTACHMENT = "00000000-0000-4000-8000-0000000000f2"
        const val PHOTO_SIZE = 1_000L
        const val HOUR_MS = 3_600_000L
        const val NEWER_COUNT = 250
    }
}
