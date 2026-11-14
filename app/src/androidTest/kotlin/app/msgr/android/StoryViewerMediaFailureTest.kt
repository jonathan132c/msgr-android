package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.messaging.StoryFiles
import app.msgr.android.ui.stories.EncryptedStoryMedia
import app.msgr.android.ui.stories.StoryViewerRoute
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Random

/**
 * MSGR-23.11-ANDROID AC5 end to end on the device: the route's real loader ([EncryptedStoryMedia] — MSGR-5.4's
 * downloader, the EncryptedFile sink at StoryFiles' path, the photo decode) against a relay serving a photo story's
 * object with one ciphertext byte flipped. The stage shows "Couldn't load this story", the viewer moves on after 5 s
 * of frame time, and filesDir/stories holds no file whose bytes are (or contain) the plaintext.
 */
@RunWith(AndroidJUnit4::class)
class StoryViewerMediaFailureTest {
    private val compose = createComposeRule()
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(scale)
            .around(compose)

    private val now = System.currentTimeMillis()
    private val plaintext = ByteArray(PLAIN_SIZE).also { Random(11).nextBytes(it) }

    /** download-url and the object store; [blob] is what the store serves. */
    private class Relay(
        private val blob: ByteArray,
    ) : HttpTransport,
        BlobTransport {
        val calls = mutableListOf<String>()

        override fun execute(request: HttpRequest): HttpResponse {
            calls += "${request.method} ${request.path}"
            return HttpResponse(OK, """{"downloadUrl":"$BLOB_URL"}""")
        }

        override fun put(
            url: String,
            headers: Map<String, String>,
            contentLength: Long,
            open: () -> InputStream,
        ): Int = error("the viewer never uploads")

        override fun get(
            url: String,
            sink: OutputStream,
        ): Int {
            calls += "GET $url"
            sink.write(blob)
            return OK
        }
    }

    @Before
    fun pinExpiryClock() {
        StoryExpiryRunner.clock = { now }
    }

    @After
    fun restoreExpiryClock() {
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    @Test
    fun aDigestMismatchShowsTheFailureNoteMovesOnAfterFiveSecondsAndLeavesNoPlaintextOnDisk() {
        scale.set("1")
        val key = AttachmentCipher.newKey()
        val nonce = AttachmentCipher.newNonce()
        val ciphertext = ByteArrayOutputStream()
        val digest = AttachmentCipher().encrypt(ByteArrayInputStream(plaintext), ciphertext, key, nonce).digest
        // The flipped byte: the middle of the object, after the digest was taken.
        val tampered = ciphertext.toByteArray().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        val relay = Relay(tampered)
        val photo =
            StoredStory(
                authorAci = VIEWER_MARA,
                timestamp = now - HOUR_MS,
                attachment = AttachmentPointer("sp1", key, nonce, digest, PLAIN_SIZE.toLong(), "image/jpeg"),
                receivedAt = now - HOUR_MS,
            )
        seedViewerConversations()
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                val dao = MsgrDb.get(targetContext()).stories
                check(dao.insert(photo) && dao.insert(textStory(VIEWER_MARA, now, "Plot 14 is ready."))) { "seed" }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MsgrTheme {
                StoryViewerRoute(VIEWER_MARA, {}, {}, clock = { now }, media = EncryptedStoryMedia(relay) { relay })
            }
        }

        compose.awaitHeld(hasTestTag(StoryViewerTags.FAILED) and hasText("Couldn't load this story"))
        assertEquals("subtitle", "1 h ago · 1 of 2", compose.subtitleText())
        assertTrue("the object was fetched: ${relay.calls}", relay.calls.any { it == "GET $BLOB_URL" })
        val stored = StoryFiles.dir(targetContext()).walkTopDown().filter { it.isFile }.toList()
        stored.forEach { file ->
            val bytes = file.readBytes()
            assertTrue("${file.name} holds the plaintext", !bytes.contentEquals(plaintext) && !bytes.containsRun(plaintext))
        }
        assertEquals("story files after a refused digest", emptyList<String>(), stored.map { it.name })

        compose.mainClock.advanceTimeBy(5_000L + 32L)
        compose.awaitHeld(hasTestTag(StoryViewerTags.TEXT) and hasText("Plot 14 is ready."))
    }

    /** True when [run]'s first 64 bytes appear anywhere in this array. */
    private fun ByteArray.containsRun(run: ByteArray): Boolean {
        val probe = run.copyOf(PROBE)
        return (0..size - PROBE).any { start -> (0 until PROBE).all { this[start + it] == probe[it] } }
    }

    private companion object {
        const val PLAIN_SIZE = 20_000
        const val PROBE = 64
        const val OK = 200
        const val BLOB_URL = "https://objects.example/sp1"
    }
}
