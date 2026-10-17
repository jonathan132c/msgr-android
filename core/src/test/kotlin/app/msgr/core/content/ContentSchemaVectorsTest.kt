package app.msgr.core.content

import app.msgr.core.profile.ProfileKey
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * docs/content-schema.md is the byte contract iOS reproduces (MSGR-3.6-ANDROID). This reads THAT file — its path is
 * passed by core/build.gradle.kts — so the doc and the codec cannot drift apart: every vector must encode to exactly
 * its bytes and padded length, decode back to the content it describes, and every vector here must be in the doc.
 */
class ContentSchemaVectorsTest {
    private class Vector(
        val name: String,
        val json: String,
        val attributes: Map<String, String>,
    )

    private val vectors: List<Vector> by lazy {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        FENCE.findAll(File(path).readText(Charsets.UTF_8)).map { match ->
            val attributes =
                match.groupValues[1].trim().split(Regex("\\s+")).associate {
                    val parts = it.split('=', limit = 2)
                    parts[0] to parts.getOrElse(1) { "" }
                }
            Vector(checkNotNull(attributes["vector"]) { "fence without a name" }, match.groupValues[2], attributes)
        }.toList()
    }

    /** What each encodable vector in the doc must decode to. */
    private val expected: Map<String, Content> =
        mapOf(
            "text-quote" to
                Content.Text(
                    1_700_000_120_000,
                    "Yes, reading it now.",
                    Quote(1_700_000_000_000, A, "Did the draft agreement come through?"),
                ),
            "text-unicode-slash" to Content.Text(T0, "Meet 6/7 at the café — 6 pm 🙂"),
            "text-escapes" to Content.Text(T0, "She said \"ok\"\nthen left \\ é"),
            "text-timer" to Content.Text(T0, "hi", expireTimerSeconds = 604_800),
            "receipt-delivery" to Content.Receipt(ReceiptType.Delivery, listOf(T0, T0 + 1_000)),
            "receipt-read" to Content.Receipt(ReceiptType.Read, listOf(T0)),
            "typing-started" to Content.Typing(TypingAction.Started, T0),
            "typing-stopped" to Content.Typing(TypingAction.Stopped, T0 + 2_000),
            "timer-update" to Content.TimerUpdate(T0, 604_800),
            "sent-sync" to Content.SentSync(B, T0, """{"v":1,"kind":"text","timestamp":$T0,"body":"there"}"""),
            "text-exactly-160" to Content.Text(T0, "x".repeat(103)),
            "attachment-photo" to
                Content.Attachment(
                    T0,
                    listOf(
                        AttachmentPointer(
                            attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
                            key = filler(0x11, 32),
                            nonce = filler(0x22, 12),
                            digest = filler(0x33, 32),
                            size = 48_213,
                            contentType = "image/jpeg",
                            width = 1600,
                            height = 1200,
                        ),
                    ),
                ),
            "attachment-voice" to
                Content.Attachment(
                    T0,
                    listOf(
                        AttachmentPointer(
                            attachmentId = "9d3c2b1a-0f4e-4d5c-8b7a-6e5f4d3c2b1a",
                            key = filler(0x11, 32),
                            nonce = filler(0x22, 12),
                            digest = filler(0x33, 32),
                            size = 12_288,
                            contentType = "audio/mp4",
                            durationMs = 3_000,
                        ),
                    ),
                    expireTimerSeconds = 604_800,
                ),
            "text-profile-key" to Content.Text(T0, "hi", profileKey = PROFILE_KEY),
            "attachment-profile-key" to
                Content.Attachment(
                    T0,
                    listOf(
                        AttachmentPointer(
                            attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
                            key = filler(0x11, 32),
                            nonce = filler(0x22, 12),
                            digest = filler(0x33, 32),
                            size = 48_213,
                            contentType = "image/jpeg",
                            width = 1600,
                            height = 1200,
                        ),
                    ),
                    expireTimerSeconds = 604_800,
                    profileKey = PROFILE_KEY,
                ),
            "text-mentions" to Content.Text(T0, "@Ines can you bring the minutes?", mentions = listOf(B)),
            "group-key" to Content.GroupKey(GROUP, filler(0x55, 32), 3),
            "sender-key-distribution" to Content.SenderKeyDistribution(GROUP, filler(0x77, 48)),
            "reaction" to Content.Reaction(T0, A, "\uD83D\uDC4D", remove = false),
            "reaction-remove" to Content.Reaction(T0, A, "\u2764", remove = true),
            "edit" to Content.Edit(T0, "Meet at 6 pm, not 5"),
            "pin" to Content.Pin(T0, A, unpin = false),
            "pin-unpin" to Content.Pin(T0, A, unpin = true),
            "call-offer" to
                Content.Call(
                    CALL_ID,
                    CallMessageType.Offer,
                    sdp = "v=0\r\no=- 4611731400430051336 2 IN IP4 127.0.0.1\r\na=fingerprint:sha-256 AB:CD:EF\r\n",
                    video = true,
                ),
            "call-ice" to
                Content.Call(
                    CALL_ID,
                    CallMessageType.Ice,
                    candidates =
                    listOf(
                        IceCandidate(
                            "0",
                            0,
                            "candidate:842163049 1 udp 1677729535 192.0.2.10 61665 typ relay raddr 0.0.0.0 rport 0 " +
                                "generation 0",
                        ),
                    ),
                ),
            "call-hangup" to
                Content.Call(CALL_ID, CallMessageType.Hangup, video = false, reason = CallEndReason.Timeout),
            "call-offer-without-sdp" to Content.Unsupported("call"),
            "unknown-kind" to Content.Unsupported("hologram"),
            "future-version" to Content.Unsupported("text"),
            "missing-body" to Content.Unsupported("text"),
            "reaction-without-target-timestamp" to Content.Unsupported("reaction"),
        )

    @Test
    fun `the doc and this test name the same vectors`() {
        val names = vectors.map { it.name }

        assertEquals(expected.keys.sorted(), names.sorted(), "vectors in docs/content-schema.md: $names")
        assertEquals(names.size, names.toSet().size, "a vector name repeats: $names")
    }

    @Test
    fun `every vector encodes to exactly its documented bytes and padded length`() {
        vectors.filter { it.attributes["decode"] == null }.forEach { vector ->
            val content = checkNotNull(expected[vector.name]) { "no expectation for ${vector.name}" }
            val documented = vector.json.toByteArray(Charsets.UTF_8)
            val encoded = ContentCodec.encodeJson(content).toByteArray(Charsets.UTF_8)
            assertArrayEquals(documented, encoded, "${vector.name} encodes as ${String(encoded, Charsets.UTF_8)}")
            assertEquals(vector.attributes["bytes"]?.toInt(), documented.size, "${vector.name} byte count")

            val padded = ContentCodec.encode(content)
            assertEquals(vector.attributes["padded"]?.toInt(), padded.size, "${vector.name} padded length")
            assertArrayEquals(documented, padded.copyOf(documented.size), "${vector.name} padded prefix")
            assertEquals(content, ContentCodec.decode(padded), "${vector.name} round trip")
        }
    }

    @Test
    fun `a 160-byte document is not padded`() {
        val vector = vectors.single { it.name == "text-exactly-160" }

        assertEquals(160, vector.json.toByteArray(Charsets.UTF_8).size, "the vector is not 160 bytes")
        assertEquals(160, ContentCodec.encode(checkNotNull(expected[vector.name])).size, "it was padded")
    }

    @Test
    fun `decode-only vectors read as Unsupported with their kind`() {
        val decodeOnly = vectors.filter { it.attributes["decode"] == "unsupported" }

        assertEquals(5, decodeOnly.size, "decode-only vectors: ${decodeOnly.map { it.name }}")
        decodeOnly.forEach { vector ->
            val decoded = ContentCodec.decode(ContentCodec.pad(vector.json.toByteArray(Charsets.UTF_8)))
            assertEquals(Content.Unsupported(vector.attributes["kind"]), decoded, "${vector.name} decoded as $decoded")
            assertEquals(expected[vector.name], decoded, "${vector.name} expectation")
        }
    }

    /** MSGR-8.2-ANDROID: every call vector writes `video`, and only an offer or answer carries an `sdp`. */
    @Test
    fun `call vectors always write video and carry sdp only on offers`() {
        val calls = vectors.filter { it.name.startsWith("call-") && it.attributes["decode"] == null }

        assertEquals(listOf("call-hangup", "call-ice", "call-offer"), calls.map { it.name }.sorted(), "call vectors")
        calls.forEach { vector ->
            assertTrue("\"video\":" in vector.json, "${vector.name} lacks video: ${vector.json}")
            assertEquals(vector.name == "call-offer", "\"sdp\":" in vector.json, "${vector.name} sdp: ${vector.json}")
        }
    }

    /** MSGR-5.6-ANDROID: the three new kinds name their target by `targetTimestamp`, and never write `timestamp`. */
    @Test
    fun `reaction, edit and pin vectors name their target by targetTimestamp only`() {
        val names = listOf("reaction", "reaction-remove", "edit", "pin", "pin-unpin")
        val targeted = vectors.filter { it.name in names }

        assertEquals(names.sorted(), targeted.map { it.name }.sorted(), "targeted vectors in the doc")
        targeted.forEach { vector ->
            assertTrue("\"targetTimestamp\":$T0" in vector.json, "${vector.name} lacks targetTimestamp: ${vector.json}")
            assertFalse("\"timestamp\"" in vector.json, "${vector.name} carries a bare timestamp: ${vector.json}")
        }
    }

    private companion object {
        fun filler(
            byte: Int,
            size: Int,
        ): ByteArray = ByteArray(size) { byte.toByte() }

        /** MSGR-2.8-ANDROID's filler profile key: 32 bytes of 0x44. */
        val PROFILE_KEY = checkNotNull(ProfileKey.of(filler(0x44, 32)))

        val FENCE = Regex("```json ([^\\n]*vector=[^\\n]*)\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
        const val T0 = 1_700_000_000_000L
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val CALL_ID = "9b1c2d3e-4f50-4a61-8b72-c3d4e5f60718"
    }
}
