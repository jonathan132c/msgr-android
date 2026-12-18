package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryComposeTags
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import app.msgr.core.content.Content
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * MSGR-23.8-ANDROID AC5a on the production upload path: a GPS-tagged photo picked on the Photo tab is posted through
 * StoryPublishing (ImageSanitizer, one encrypted upload, the story document), and what Mara downloads, verifies and
 * decrypts carries no location or capture time. Each stage is its own named step, so a download failure, a digest
 * mismatch and a decrypt failure each fail with their own message.
 */
@RunWith(AndroidJUnit4::class)
class StoryComposeExifTest : StoryComposeDeviceTest() {
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aGpsTaggedPhotoStoryUploadsOnceAndTheDecryptedBlobHasNoLocation() {
        val original = testAsset(GPS_TAGGED_ASSET)
        val before = ExifInterface(ByteArrayInputStream(original))
        assertNotNull("the asset has no GPS position, so the check below would pass vacuously", before.latLong)
        pick = { pickedFile("gps-story.jpg", original) }
        seedChat(mara, "Mara Okafor")
        seedChat(jonas, "Jonas Weber")
        host()
        awaitStoriesReady()

        compose.onNodeWithTag(StoriesTags.NEW_PHOTO).performClick()
        compose.onNodeWithText("Photos").performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        // Post enables once the picked photo is in (the picker answered, the state holds it).
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.POST) and isEnabled()) }
        tapPost()
        awaitRoute(MsgrRoutes.STORIES)

        // Step 1, download: one upload for both recipients, one stored object, and the pointer names it.
        val uploads = relay.requests.count { it == "POST /v1/attachments/upload-url" }
        assertEquals("upload-url requests for two recipients", 1, uploads)
        assertEquals("stored objects", 1, relay.blobs.size)
        val stories = listOf(mara, jonas).map { peer ->
            relay.opened(peer).filterIsInstance<Content.Story>().single()
        }
        assertEquals("one pointer for both recipients", 1, stories.map { it.attachment }.toSet().size)
        stories.forEach { assertNull("a photo story carried text", it.text) }
        val pointer = checkNotNull(stories.first().attachment) { "the story carried no attachment" }
        val ciphertext = checkNotNull(relay.blobs[pointer.attachmentId]) { "download: no object ${pointer.attachmentId}" }

        // Step 2, digest: the SHA-256 of the ciphertext is what the pointer promised.
        val digest = MessageDigest.getInstance("SHA-256").digest(ciphertext)
        assertTrue("digest: the ciphertext does not match the pointer's", digest.contentEquals(pointer.digest))

        // Step 3, decrypt: the key opens it to a JPEG.
        val plaintext = ByteArrayOutputStream()
        val opened =
            AttachmentCipher().decrypt(
                ciphertext.size.toLong(),
                { ciphertext.inputStream() },
                plaintext,
                pointer.key,
                pointer.nonce,
                pointer.digest,
            )
        assertEquals("decrypt", AttachmentDecryptResult.Decrypted(pointer.size), opened)

        // Step 4, the metadata: no GPS position and no other tag the sanitizer names.
        val after = ExifInterface(ByteArrayInputStream(plaintext.toByteArray()))
        assertNull("a location survived the story's upload path", after.latLong)
        ImageSanitizer.METADATA_TAGS.forEach { tag ->
            assertNull("$tag survived: ${after.getAttribute(tag)}", after.getAttribute(tag))
        }
    }
}
