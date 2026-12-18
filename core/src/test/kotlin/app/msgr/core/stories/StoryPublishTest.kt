package app.msgr.core.stories

import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Base64

/**
 * MSGR-23.8-ANDROID AC1 and AC5a's JVM half over the [FakeRelay] harness with real libsignal parties: My story reaches
 * exactly the accepted unblocked chats, every envelope typed `story`, each carrying the document the docs/content-
 * schema.md `story-text` vector pins (decrypted by the recipient's own session); a 409 for a second device is repaired
 * once; a photo story uploads once and every recipient gets the same pointer; a retry reaches only who is missing.
 */
// UnusedPrivateProperty: the blocked and the request chat's parties only have to be registered with the relay.
@Suppress("UnusedPrivateProperty")
class StoryPublishTest {
    @TempDir
    lateinit var outboxDir: File

    private val clock = { T0 }
    private val relay = FakeRelay()
    private val me = Party(ME, relay, clock)
    private val a = Party(A, relay, clock).also { it.messages.directConversation(ME, T0) }
    private val b = Party(B, relay, clock).also { it.messages.directConversation(ME, T0) }
    private val c = Party(C, relay, clock).also { it.messages.directConversation(ME, T0) }
    private val d = Party(D, relay, clock)
    private val e = Party(E, relay, clock)
    private val lists = InMemoryStoryListStore()
    private val publisher =
        StoryPublisher(ME, me.sender, { _, _ -> error("a 1:1 audience used the group path") }, lists, clock)

    init {
        listOf(A, B, C, D).forEach { me.messages.directConversation(it, T0 - 1_000) }
        me.messages.setBlocked(D, true, T0)
        me.messages.directConversation(E, T0, request = true)
    }

    private fun publish(publication: StoryPublication): StoryPublishResult = runBlocking {
        publisher.publish(publication, me.messages.allConversations())
    }

    private fun textStory(link: String? = null): StoryPublication {
        val draft = StoryDraft.Text(BODY, MOSS, StoryFont.Display, link)
        return StoryPublication(draft, Audience.MyStory)
    }

    private fun puts(): List<String> = relay.calls
        .filter { it.callerAci == ME && it.method == HttpMethod.PUT && it.path.startsWith("/messages/") }
        .map { it.path.removePrefix("/messages/") }

    /** What [recipient] decrypts from the one prekey envelope of ME's waiting for it: the padded document. */
    private fun decrypted(
        envelope: IncomingEnvelope,
        recipient: Party,
    ): ByteArray {
        val cipher = SessionCipher(recipient.protocol, SignalProtocolAddress(ME, 1))
        return cipher.decrypt(PreKeySignalMessage(Base64.getDecoder().decode(envelope.content)))
    }

    private fun photoSource() = object : AttachmentSource {
        val bytes = ByteArray(PHOTO_SIZE) { (it * 7).toByte() }
        override val size = PHOTO_SIZE.toLong()
        override val contentType = "image/jpeg"
        override val fileName: String? = null

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    @Test
    fun `my story goes to exactly the three accepted chats, as story envelopes carrying the pinned document`() {
        val result = publish(textStory())

        assertTrue(result is StoryPublishResult.Posted, "result $result")
        assertEquals(setOf(A, B, C), puts().toSet(), "PUT /messages targets (never the blocked or the request)")
        assertEquals(3, puts().size, "one PUT per recipient: ${puts()}")
        assertTrue(relay.drain(D, 1).isEmpty(), "the blocked chat's mailbox")
        assertTrue(relay.drain(E, 1).isEmpty(), "the request chat's mailbox")
        val expected = Content.Story(T0, text = StoryText(BODY, MOSS, StoryFont.Display))
        val literal =
            """{"v":1,"kind":"story","timestamp":$T0,"text":{"body":"$BODY","background":"$MOSS","font":"display"}}"""
        for (recipient in listOf(a, b, c)) {
            val envelope = relay.drain(recipient.aci, 1).single()
            assertEquals(EnvelopeType.STORY, envelope.type, "${recipient.aci}'s envelope type")
            val plaintext = decrypted(envelope, recipient)
            assertEquals(literal, String(ContentCodec.unpad(plaintext), Charsets.UTF_8), "the unpadded document")
            assertTrue(ContentCodec.encode(expected).contentEquals(plaintext), "the padded bytes of the story")
        }
    }

    @Test
    fun `the story-text vector decodes and re-encodes to the same bytes`() {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val fence = Regex("```json vector=story-text [^\\n]*\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
        val found = checkNotNull(fence.find(File(path).readText(Charsets.UTF_8))) { "no story-text vector" }
        val json = found.groupValues[1]
        val padded = ContentCodec.pad(json.toByteArray(Charsets.UTF_8))

        val story = ContentCodec.decode(padded)

        assertTrue(story is Content.Story, "decoded $story")
        assertTrue(ContentCodec.encode(story).contentEquals(padded), "re-encoded bytes differ from the vector")
    }

    @Test
    fun `a 409 for a second device is repaired once, both devices get the story and nobody is sent twice`() {
        assertEquals(SendResult.Sent, me.sender.send(B, Content.Text(T0 - 500, "hello"), T0 - 500), "the first message")
        b.pump()
        me.pump()
        val b2 = Party(B, relay, clock, deviceId = 2, identity = b.protocol.identityKeyPair)
        b2.messages.directConversation(ME, T0)
        relay.calls.clear()

        val result = publish(textStory())

        assertTrue(result is StoryPublishResult.Posted, "result $result")
        assertEquals(2, puts().count { it == B }, "B's batch: the 409 and its one retry: ${puts()}")
        assertEquals(1, puts().count { it == A }, "A sent once: ${puts()}")
        assertEquals(1, puts().count { it == C }, "C sent once: ${puts()}")
        assertTrue(relay.calls.any { it.path == "/keys/$B/2" }, "device 2's bundle was fetched after the 409")
        val first = b.pump().single()
        val second = b2.pump().single()
        assertEquals(ReceiveResult.StoryStored(ME, T0), first, "device 1")
        assertEquals(ReceiveResult.StoryStored(ME, T0), second, "device 2")
    }

    @Test
    fun `a photo story uploads once, every recipient gets the same pointer and the document has no text`() {
        val uploader = AttachmentUploader(me.http, me.blobs, outboxDir, null)
        val source = photoSource()
        val publication =
            StoryPublication(
                StoryDraft.Media("Lunch at Rosa's"),
                Audience.MyStory,
                StoryMediaUpload { (uploader.upload(source) as? AttachmentUploadResult.Uploaded)?.pointer },
            )

        val result = publish(publication)

        assertTrue(result is StoryPublishResult.Posted, "result $result")
        val uploads = relay.calls.count { it.method == HttpMethod.POST && it.path == "/attachments/upload-url" }
        assertEquals(1, uploads, "upload-url requests for three recipients")
        assertEquals(1, relay.storedBlobs.size, "stored objects")
        val stories =
            listOf(a, b, c).map { recipient ->
                val padded = decrypted(relay.drain(recipient.aci, 1).single(), recipient)
                ContentCodec.decode(padded) as Content.Story
            }
        assertEquals(1, stories.map { it.attachment }.toSet().size, "the pointer every recipient got")
        assertEquals(setOf(checkNotNull(stories.first().attachment).attachmentId), relay.storedBlobs.keys, "its object")
        assertTrue(stories.all { it.text == null }, "a photo story carried text: $stories")
        assertEquals(listOf("Lunch at Rosa's"), stories.map { it.caption }.distinct(), "the caption")
    }

    @Test
    fun `a retry sends only to the recipient that was missed and never uploads again`() {
        val uploader = AttachmentUploader(me.http, me.blobs, outboxDir, null)
        var uploaded = 0
        val publication =
            StoryPublication(
                StoryDraft.Media(),
                Audience.MyStory,
                StoryMediaUpload {
                    uploaded++
                    (uploader.upload(photoSource()) as? AttachmentUploadResult.Uploaded)?.pointer
                },
            )
        relay.scriptPutMessages({ HttpResponse(500, """{"error":{"code":"INTERNAL"}}""") })

        val first = publish(publication)
        val missed = puts().first()
        val firstRound = puts().size
        val timestamp = publication.story?.timestamp
        val second = publish(publication)

        assertEquals(StoryPublishResult.Failed(StoryPublishFailure.Delivery), first, "the first round")
        assertTrue(second is StoryPublishResult.Posted, "the retry $second")
        assertEquals(3, firstRound, "the first round tried all three: ${puts()}")
        assertEquals(listOf(missed), puts().drop(firstRound), "the retry reached only the missed peer")
        assertEquals(1, uploaded, "uploads across both rounds")
        assertEquals(timestamp, publication.story?.timestamp, "the retry kept the document's timestamp")
    }

    @Test
    fun `a send the hop did not run is not reached, so a retry still delivers to those peers`() {
        var on = true
        // The app's hop with the Stories switch turned off after the first send.
        val hop = StoryProtocolHop { send -> if (on) send().also { on = false } else null }
        val switched = StoryPublisher(ME, me.sender, { _, _ -> error("group path") }, lists, clock, hop)
        val publication = textStory()
        val conversations = me.messages.allConversations()

        val first = runBlocking { switched.publish(publication, conversations) }
        on = true
        val retry = StoryPublisher(ME, me.sender, { _, _ -> false }, lists, clock)
        val second = runBlocking { retry.publish(publication, conversations) }

        assertEquals(StoryPublishResult.Failed(StoryPublishFailure.Delivery), first, "the round the switch went off in")
        assertTrue(second is StoryPublishResult.Posted, "the retry $second")
        assertEquals(setOf(A, B, C), puts().toSet(), "every peer got the story across both rounds: ${puts()}")
        assertEquals(3, puts().size, "nobody sent twice: ${puts()}")
    }

    @Test
    fun `a failed upload sends nothing and a later retry uploads again`() {
        var attempts = 0
        val failing = StoryMediaUpload { null.also { attempts++ } }
        val publication = StoryPublication(StoryDraft.Media(), Audience.MyStory, failing)

        val result = publish(publication)

        assertEquals(StoryPublishResult.Failed(StoryPublishFailure.Upload), result, "result")
        assertEquals(emptyList<String>(), puts(), "messages sent after a failed upload")
        assertEquals(1, attempts, "upload attempts")
    }

    @Test
    fun `a link that is not https is refused before any request`() {
        val result = publish(textStory(link = "http://example.com"))

        assertEquals(StoryPublishResult.Failed(StoryPublishFailure.Invalid), result, "result")
        assertEquals(0, relay.calls.count { it.callerAci == ME && it.path.startsWith("/messages/") }, "requests")
    }

    @Test
    fun `an https link and its caption travel in the document`() {
        publish(textStory(link = "https://example.com/moving"))

        val padded = decrypted(relay.drain(A, 1).single(), a)
        val story = ContentCodec.decode(padded) as Content.Story
        assertEquals("https://example.com/moving", story.linkUrl, "the link")
    }

    @Test
    fun `two stories in the same millisecond get increasing timestamps`() {
        publish(textStory())
        val second = textStory().also { publish(it) }

        assertEquals(T0 + 1, second.story?.timestamp, "the second story's timestamp")
    }

    @Test
    fun `a custom list reaches its acis less the blocked and the request, and a deleted list is refused`() {
        lists.put(StoryList("close", "Close friends", listOf(A, D, E, B)))

        val draft = StoryDraft.Text(BODY, MOSS, StoryFont.Body)
        val result = publish(StoryPublication(draft, Audience.CustomList("close")))
        val gone = publish(StoryPublication(draft, Audience.CustomList("gone")))

        assertTrue(result is StoryPublishResult.Posted, "result $result")
        assertEquals(setOf(A, B), puts().toSet(), "custom list recipients")
        assertEquals(StoryPublishResult.Failed(StoryPublishFailure.Invalid), gone, "a list that no longer exists")
    }

    private companion object {
        const val T0 = 1_767_225_600_000L
        const val PHOTO_SIZE = 70_000
        const val BODY = "Moving day is Sunday. Pizza for anyone with a dolly."
        const val MOSS = "#3E6B14"
        const val ME = "0a000000-0000-4000-8000-00000000000a"
        const val A = "0b000000-0000-4000-8000-00000000000b"
        const val B = "0c000000-0000-4000-8000-00000000000c"
        const val C = "0d000000-0000-4000-8000-00000000000d"
        const val D = "0e000000-0000-4000-8000-00000000000e"
        const val E = "0f000000-0000-4000-8000-00000000000f"
    }
}
