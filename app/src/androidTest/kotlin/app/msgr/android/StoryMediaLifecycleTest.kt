package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.EncryptedStoryStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.messaging.StoryFiles
import app.msgr.android.messaging.StoryMediaRuntime
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.attachments.PointerDownload
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class StoryMediaLifecycleTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule()).around(FreshStoryFilesRule())

    private val now = System.currentTimeMillis()

    @After
    fun cleanup() {
        StoryFiles.dir(targetContext()).deleteRecursively()
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    @Test
    fun successfulMediaIsEncryptedAtRestReopensAfterPublicationAndIsDeletedByExpiry() = runBlocking {
        val plain = testAsset(GPS_TAGGED_ASSET)
        val sealed = SealedAttachment.of(plain, "story-good")
        val story = mediaStory(sealed)
        seedViewer(listOf(story))
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()) }
        assertEquals("verified publication", PointerDownload.Ready, StoryMediaRuntime.load(targetContext(), db, story, { now }, server, server))
        val file = StoryFiles.fileFor(targetContext(), story)
        assertFalse("plaintext persisted", file.readBytes().containsSequence(plain))
        // A fresh store must decrypt after staging moved; the basename-associated data must remain intact.
        assertArrayEquals("reopened encrypted media", plain, EncryptedStoryStore(targetContext()).openPlaintext(story).use { it.readBytes() })
        StoryExpiryRunner.clock = { story.expiresAt }
        StoryExpiryRunner.expireNow(targetContext())
        assertFalse("expiry kept story file", file.exists())
    }

    @Test
    fun clearDuringBlockedDownloadCannotResurrectMedia() = blockedDownload(expire = false)

    @Test
    fun expiryDuringBlockedDownloadCannotResurrectMedia() = blockedDownload(expire = true)

    private fun blockedDownload(expire: Boolean) = runBlocking {
        val sealed = SealedAttachment.of(testAsset(GPS_TAGGED_ASSET), "story-blocked")
        val story = mediaStory(sealed)
        seedViewer(listOf(story))
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocked = object : BlobTransport by server {
            override fun get(url: String, sink: OutputStream): Int {
                requested.countDown()
                check(release.await(10, TimeUnit.SECONDS)) { "download release signal timed out" }
                return server.get(url, sink)
            }
        }
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()) }
        val download = async(Dispatchers.IO) { StoryMediaRuntime.load(targetContext(), db, story, { now }, server, blocked) }
        try {
            assertTrue("download-start signal", requested.await(10, TimeUnit.SECONDS))
            if (expire) {
                StoryExpiryRunner.clock = { story.expiresAt }
                StoryExpiryRunner.expireNow(targetContext())
            } else {
                StoryExpiryRunner.clear(targetContext())
            }
            release.countDown()
            assertEquals("late publication refused", PointerDownload.Refused, download.await())
            assertFalse("late download restored file", StoryFiles.fileFor(targetContext(), story).exists())
            assertTrue("stage survived completion", StoryFiles.dir(targetContext()).walkTopDown().none { it.isFile })
        } finally {
            release.countDown()
            download.join()
        }
    }

    @Test
    fun finalTagFailureDeletesPartialEncryptedStage() = runBlocking {
        val sealed = SealedAttachment.of(ByteArray(AttachmentCipher.CHUNK_SIZE + 40) { 42 }, "story-tag")
        val corrupt = sealed.ciphertext.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val forged = SealedAttachment(corrupt, sealed.pointer.copy(digest = MessageDigest.getInstance("SHA-256").digest(corrupt)))
        val story = mediaStory(forged)
        seedViewer(listOf(story))
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = corrupt }
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()) }
        assertEquals("tag failure", PointerDownload.DecryptFailed, StoryMediaRuntime.load(targetContext(), db, story, { now }, server, server))
        assertTrue("partial encrypted files survived", StoryFiles.dir(targetContext()).walkTopDown().none { it.isFile })
    }

    private fun mediaStory(sealed: SealedAttachment): StoredStory = viewerStories(now)[1].copy(
        text = null,
        attachment = sealed.pointer,
    )
}
