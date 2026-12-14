// The fixture's sizes, the text's place and the brightness thresholds are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.BurnExport
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.PhotoEditPainter
import app.msgr.android.attachments.VideoTextBurnProbe
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import app.msgr.core.attachments.Mp4Metadata
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-31.23-ANDROID AC2's Send clause, end to end through the production send: a clip (AVC/AAC, grey frames) carrying
 * one text item "MM" is burned by Media3 Transformer, re-muxed metadata-free, encrypted and uploaded over [ShareRelay].
 * What the peer gets is read in three named steps (DOWNLOAD, DIGEST, DECRYPT), written to a scratch file, and a frame
 * from the middle of the clip is DECODED: the share of bright pixels inside the text's measured box is high, a pixel
 * outside it is still the fixture's grey, and a control send with no edits has no bright box. [VideoTextBurnProbe] saw
 * exactly ONE Transformer export that succeeded with a named encoder — the "produced by Media3 Transformer" clause, apart
 * from merely seeing text. A clip coded sideways (display matrix of 90 degrees) gets its text upright at the same place.
 * The delivered bytes pass [Mp4Metadata.requireClean], and the capture and record-temp directories are empty after.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendVideoTextFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val scratch = File(targetContext().cacheDir, "camera-send-video-text").also { it.mkdirs() }
    private val exports = CopyOnWriteArrayList<BurnExport>()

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
        VideoTextBurnProbe.onExport = null
        scratch.deleteRecursively()
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }

    private val edits = PhotoEdits.None.withText(EditEntry.Text(1L, "MM", NormPoint(0.5f, 0.5f), 3f))

    @Test
    fun textBurnedIntoAClipArrivesInItsDecodedFramesFromOneTransformerExport() {
        val frame = frameOf(deliver(StoryVideoFixture.mp4(320, 240), edits))

        assertTrue("bright text inside its box: ${brightShare(frame, textBox(frame))}", brightShare(frame, textBox(frame)) > MIN_SHARE)
        assertTrue("the grey is untouched far from the text", brightShare(frame, RectF(0f, 0f, 20f, 20f)) == 0.0)
        assertEquals("Transformer exports: $exports", 1, exports.size)
        assertTrue("the export succeeded", exports.single().succeeded)
        assertNotNull("the encoder that wrote it", exports.single().videoEncoderName)
    }

    @Test
    fun aClipCodedSidewaysGetsItsTextUprightAtTheSamePlace() {
        val frame = frameOf(deliver(StoryVideoFixture.mp4(320, 240, rotation = 90), edits))

        assertEquals("the delivered frame is upright (portrait)", true, frame.height > frame.width)
        assertTrue("bright text inside its box: ${brightShare(frame, textBox(frame))}", brightShare(frame, textBox(frame)) > MIN_SHARE)
        assertEquals("one export", 1, exports.size)
    }

    @Test
    fun theSameClipSentWithNoEditsHasNoBrightBoxAndNoExport() {
        val frame = frameOf(deliver(StoryVideoFixture.mp4(320, 240), PhotoEdits.None))

        assertEquals("a bright box in the control", 0.0, brightShare(frame, textBox(frame)), 0.0)
        assertEquals("no Transformer export without text: $exports", 0, exports.size)
    }

    private fun textBox(frame: Bitmap): RectF {
        val plan = FlattenPlan.of(frame.width, frame.height, edits)
        val face = EditTextFace.display(targetContext())
        return PhotoEditPainter.textBounds(edits.texts.single(), plan, minOf(frame.width, frame.height).toFloat(), face)
    }

    private fun brightShare(
        frame: Bitmap,
        box: RectF,
    ): Double {
        var bright = 0
        var all = 0
        for (y in box.top.toInt().coerceAtLeast(0)..box.bottom.toInt().coerceAtMost(frame.height - 1)) {
            for (x in box.left.toInt().coerceAtLeast(0)..box.right.toInt().coerceAtMost(frame.width - 1)) {
                val p = frame.getPixel(x, y)
                all++
                if ((Color.red(p) + Color.green(p) + Color.blue(p)) / 3 > BRIGHT) bright++
            }
        }
        return if (all == 0) 0.0 else bright.toDouble() / all
    }

    /** One frame from the middle of the delivered clip, decoded by the platform, as the peer's player would show it. */
    private fun frameOf(delivered: File): Bitmap {
        Mp4Metadata.requireClean(delivered)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(delivered.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            return checkNotNull(retriever.getFrameAtTime(duration * 1000 / 2, MediaMetadataRetriever.OPTION_CLOSEST)) {
                "no frame decoded from the delivered clip"
            }
        } finally {
            retriever.release()
        }
    }

    /** Sends [clip] with [list] and returns the delivered clip written to a scratch file after the three named steps. */
    private fun deliver(
        clip: ByteArray,
        list: PhotoEdits,
    ): File = runBlocking {
        VideoTextBurnProbe.onExport = { exports += it }
        val app = targetContext()
        val chat = ConversationFixture.conversation().copy(peerAci = mara.aci)
        MsgrDb.get(app).conversations.upsert(chat)
        val runtime = checkNotNull(Messaging.get(app)) { "no messaging runtime" }
        val store = CaptureStore(app)
        val id = store.newId()
        CaptureStore.prepareVideoTemp(app)
        store.videoTemp(id).writeBytes(clip)
        store.sealVideo(id, store.videoTemp(id))
        val answered = CompletableDeferred<CaptureSendOutcome>()
        runtime.attachments.sendCapture(id, CaptureSendPlan(false, listOf(chat), emptyList()), null, list, null) {
            answered.complete(it.outcome)
        }
        assertEquals("the send's answer", CaptureSendOutcome.Enqueued, withTimeout(SEND_TIMEOUT_MS) { answered.await() })

        awaitThat("the encrypted attachment message on the relay") { relay.opened().any { it is Content.Attachment } }
        val pointer = relay.opened().filterIsInstance<Content.Attachment>().single().attachments.single()
        // (1) DOWNLOAD: the blob the pointer names answers and is not empty.
        val blob = relay.blobs[pointer.attachmentId]
        assertTrue("DOWNLOAD: no blob on the relay for pointer ${pointer.attachmentId}", blob != null && blob.isNotEmpty())
        // (2) DIGEST: the ciphertext hashes to the pointer's digest.
        val digest = MessageDigest.getInstance("SHA-256").digest(checkNotNull(blob))
        assertTrue("DIGEST: the blob does not hash to the pointer's digest", digest.contentEquals(pointer.digest))
        // (3) DECRYPT: the pointer's key opens it.
        val out = File(scratch, "delivered.mp4")
        out.writeBytes(decrypt(blob, pointer))
        awaitThat("the capture deleted after the send") { captureFiles().isEmpty() }
        assertEquals("record temps after the send", emptyList<String>(), recordTempDir().list().orEmpty().toList())
        assertNull("a send.mp4 left behind", recordTempDir().listFiles()?.firstOrNull { it.name.endsWith(".send.mp4") })
        out
    }

    private fun decrypt(
        blob: ByteArray,
        pointer: AttachmentPointer,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val result = AttachmentCipher().decrypt(blob.size.toLong(), { ByteArrayInputStream(blob) }, out, pointer.key, pointer.nonce, pointer.digest)
        assertTrue("DECRYPT: $result", result is AttachmentDecryptResult.Decrypted)
        return out.toByteArray()
    }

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
        const val SEND_TIMEOUT_MS = 240_000L
        const val POLL_MS = 100L

        /** The fixture's flat grey is far below this; the burned text is white. */
        const val BRIGHT = 170
        const val MIN_SHARE = 0.05
    }
}
