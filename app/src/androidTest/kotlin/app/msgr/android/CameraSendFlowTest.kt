package app.msgr.android

import android.os.SystemClock
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/**
 * MSGR-31.19-ANDROID AC4 and AC5, end to end through the production send: a camera capture that really carries
 * metadata ([CameraSendFixtures]) is sent by the messaging runtime's own [app.msgr.android.messaging.AttachmentRuntime]
 * .sendCapture to Mara's chat over [ShareRelay] (TLS relay + object store). The peer decrypts the message the outbox
 * PUT on the relay, and the blob its pointer names is decrypted with that pointer: the JPEG read with ExifInterface and
 * the MP4 with MediaMetadataRetriever and :core's box walker carry no location, device or time — so the bytes that went
 * out are the stripped ones, not the capture as recorded. After the send the capture directory and the record temps
 * are empty and MediaStore's image and video counts are unchanged. Every wait is on its effect (the send's own answer,
 * the relay's request, the file's absence), bounded and named.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val scratch = File(targetContext().cacheDir, "camera-send-flow").also { it.mkdirs() }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())

    @After
    fun clean() {
        scratch.deleteRecursively()
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }

    @Test
    fun aSentPhotoReachesTheRelayWithNoExifAndLeavesNoCaptureOrMediaStoreRow() {
        val tagged = CameraSendFixtures.taggedJpeg(scratch)
        // Precondition: what is sent really carries the tags.
        val before = ExifInterface(ByteArrayInputStream(tagged))
        CameraSendFixtures.JPEG_TAGS.forEach { assertTrue("the fixture has no $it", before.getAttribute(it) != null) }

        val (pointer, delivered) = send(CAPTION) { store, id -> store.open(id).use { it.write(tagged) } }

        assertEquals("pointer content type", "image/jpeg", pointer.contentType)
        assertTrue("the peer's decrypted attachment is not a JPEG", delivered.isJpeg())
        assertFalse("the capture went out as recorded", delivered.contentEquals(tagged))
        val after = ExifInterface(ByteArrayInputStream(delivered))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it reached the peer", after.getAttribute(it)) }
        assertNull("a location reached the peer", after.latLong)
    }

    @Test
    fun aSentClipReachesTheRelayWithNoLocationOrTimeAndLeavesNoCaptureOrMediaStoreRow() {
        val tagged = CameraSendFixtures.taggedMp4()

        val (pointer, delivered) =
            send(CAPTION) { store, id ->
                CaptureStore.prepareVideoTemp(targetContext())
                store.videoTemp(id).writeBytes(tagged)
                store.sealVideo(id, store.videoTemp(id))
            }

        assertTrue("pointer content type ${pointer.contentType}", pointer.contentType.startsWith("video/"))
        val clip = File(scratch, "delivered.mp4").also { it.writeBytes(delivered) }
        CameraSendMetadataTest.assertCleanAndPlayable(clip)
    }

    /**
     * Writes a capture with [write], sends it to Mara's chat with [caption] through the runtime, and returns the
     * pointer the peer decrypted and the blob's plaintext; then checks AC5's after-send state.
     */
    private fun send(
        caption: String,
        write: (CaptureStore, String) -> Unit,
    ): Pair<AttachmentPointer, ByteArray> = runBlocking {
        val app = targetContext()
        val chat = ConversationFixture.conversation().copy(peerAci = mara.aci)
        MsgrDb.get(app).conversations.upsert(chat)
        val runtime = checkNotNull(Messaging.get(app)) { "no messaging runtime" }
        val store = CaptureStore(app)
        val id = store.newId()
        write(store, id)
        assertTrue("no capture before the send", captureFiles().isNotEmpty())
        val images = mediaStoreCount(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val videos = mediaStoreCount(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)

        val answered = CompletableDeferred<CaptureSendOutcome>()
        val plan = CaptureSendPlan(false, listOf(chat), emptyList())
        runtime.attachments.sendCapture(id, plan, caption, PhotoEdits.None, null) { answered.complete(it.outcome) }
        val outcome = withTimeout(SEND_TIMEOUT_MS) { answered.await() }
        assertEquals("the send's answer", CaptureSendOutcome.Enqueued, outcome)

        awaitThat("the encrypted attachment message on the relay") {
            relay.opened().any { it is Content.Attachment }
        }
        val message = relay.opened().filterIsInstance<Content.Attachment>().single()
        assertEquals("the caption the peer reads", caption, message.body)
        val pointer = message.attachments.single()
        val blob = checkNotNull(relay.blobs[pointer.attachmentId]) { "no blob uploaded for the pointer" }
        assertEquals("objects uploaded", 1, relay.blobs.size)

        // AC5: nothing of the capture is left, and nothing reached the shared gallery.
        awaitThat("the capture deleted after the send") { captureFiles().isEmpty() }
        assertEquals("capture directory after the send", emptyList<String>(), captureFiles().map { it.name })
        assertEquals("record temps after the send", emptyList<String>(), recordTempDir().list().orEmpty().toList())
        assertEquals("MediaStore images after the send", images, mediaStoreCount(MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
        assertEquals("MediaStore videos after the send", videos, mediaStoreCount(MediaStore.Video.Media.EXTERNAL_CONTENT_URI))
        pointer to openBlob(blob, pointer)
    }

    private fun mediaStoreCount(uri: android.net.Uri): Int = targetContext().contentResolver
        .query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)
        ?.use { it.count } ?: 0

    /** Waits until [done] holds, checking it every [POLL_MS]; fails naming [what] after [SEND_TIMEOUT_MS]. */
    private fun awaitThat(
        what: String,
        done: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + SEND_TIMEOUT_MS
        while (!done()) {
            check(SystemClock.uptimeMillis() < deadline) { "$what: not within $SEND_TIMEOUT_MS ms" }
            SystemClock.sleep(POLL_MS)
        }
    }

    private companion object {
        const val CAPTION = "Lunch at Rosa’s"
        const val SEND_TIMEOUT_MS = 45_000L
        const val POLL_MS = 50L
    }
}
