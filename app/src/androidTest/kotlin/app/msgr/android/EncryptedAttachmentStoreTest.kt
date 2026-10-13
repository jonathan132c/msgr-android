// The test reads the stored file back through androidx.security.crypto's EncryptedFile, deprecated upstream; it is the
// storage MSGR-5.4-ANDROID names (see EncryptedAttachmentStore), so the deprecation is suppressed for this file only.
@file:Suppress("DEPRECATION")

package app.msgr.android

import androidx.security.crypto.EncryptedFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredAttachment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * MSGR-5.4-ANDROID AC5: a received JPEG, downloaded and verified by the real AttachmentDownloader from a fake object
 * store, lands under filesDir/attachments as an EncryptedFile — its raw bytes are NOT a JPEG, and EncryptedFile with
 * the device's MasterKey opens it back to exactly the JPEG. A tampered download leaves nothing there and reads Failed.
 */
@RunWith(AndroidJUnit4::class)
class EncryptedAttachmentStoreTest {
    @get:Rule
    val attachments = FreshAttachmentsRule()

    private val states = mutableListOf<Triple<String, Int, AttachmentState>>()

    private fun row(sealed: SealedAttachment) = MessageRow(
        id = MESSAGE_ID,
        conversationId = "c",
        senderAci = ConversationFixture.MARA_ACI,
        sentAt = 1,
        kind = MessageKind.Attachment,
        attachments = listOf(StoredAttachment(0, sealed.pointer, AttachmentState.Pending)),
    )

    private fun downloader(
        server: FakeAttachmentServer,
        store: EncryptedAttachmentStore,
    ) = AttachmentDownloader(server, server, store.tempDir, store, { id, index, state -> states += Triple(id, index, state) })

    @Test
    fun aDownloadedJpegIsEncryptedAtRestAndOpensThroughEncryptedFile() {
        val jpeg = testAsset(GPS_TAGGED_ASSET)
        val sealed = SealedAttachment.of(jpeg, "00000000-0000-4000-8000-0000000000e1")
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val store = EncryptedAttachmentStore(targetContext())

        val result = downloader(server, store).download(row(sealed))

        assertEquals("download result", mapOf(0 to AttachmentState.Ready), result)
        assertEquals("stored state", listOf(Triple(MESSAGE_ID, 0, AttachmentState.Ready)), states)
        val file = File(attachmentsRoot(), "$MESSAGE_ID/0")
        assertTrue("no file at $file; files: ${attachmentFiles()}", file.isFile)
        val raw = FileInputStream(file).use { it.readBytes() }
        assertTrue("the raw file starts like a JPEG", !raw.isJpeg())
        val app = targetContext()
        val opened =
            EncryptedFile
                .Builder(app, file, DeviceCredentialStore.masterKey(app), EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB)
                .build()
                .openFileInput()
                .use { it.readBytes() }
        assertTrue("EncryptedFile did not yield a JPEG", opened.isJpeg())
        assertArrayEquals("EncryptedFile yields the received JPEG", jpeg, opened)
        assertEquals("staged ciphertext left behind", emptyList<String>(), store.tempDir.list()?.toList().orEmpty())
    }

    @Test
    fun aTamperedDownloadIsFailedAndLeavesNoFile() {
        val sealed = SealedAttachment.of(testAsset(GPS_TAGGED_ASSET), "00000000-0000-4000-8000-0000000000e2")
        val tampered = sealed.ciphertext.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = tampered }
        val store = EncryptedAttachmentStore(targetContext())

        val result = downloader(server, store).download(row(sealed))

        assertEquals("download result", mapOf(0 to AttachmentState.Failed), result)
        assertEquals("stored state", listOf(Triple(MESSAGE_ID, 0, AttachmentState.Failed)), states)
        assertEquals("files under filesDir/attachments", emptyList<String>(), attachmentFiles())
        assertEquals("staged ciphertext left behind", emptyList<String>(), store.tempDir.list()?.toList().orEmpty())
    }

    /** Review fix: a sender-sized "voice note" past the cap is refused as an IOException, never read whole. */
    @Test
    fun readingMoreThanTheCapThrowsInsteadOfFillingTheHeap() {
        val store = EncryptedAttachmentStore(targetContext())
        val stored = ByteArray(CAP + 1) { it.toByte() }
        store.open(MESSAGE_ID, 0).use { it.write(stored) }

        assertArrayEquals("read at its exact size", stored, store.readPlaintext(MESSAGE_ID, 0, stored.size.toLong()))
        val refused = runCatching { store.readPlaintext(MESSAGE_ID, 0, CAP.toLong()) }.exceptionOrNull()
        assertTrue("over the cap: $refused", refused is IOException)
    }

    private companion object {
        const val MESSAGE_ID = "m-encrypted-at-rest"
        const val CAP = 200_000
    }
}
