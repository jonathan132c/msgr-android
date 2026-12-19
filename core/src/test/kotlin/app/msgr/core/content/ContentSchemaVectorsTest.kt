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

    private val groupCopy = Content.GroupSentSync(GROUP, T0, """{"v":1,"kind":"text","timestamp":$T0,"body":"there"}""")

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
            // MSGR-22.1-ANDROID: the optional groupId, after timestamp; the two 1:1 vectors above stay byte-identical.
            "typing-started-group" to Content.Typing(TypingAction.Started, T0, GROUP),
            "typing-stopped-group" to Content.Typing(TypingAction.Stopped, T0 + 2_000, GROUP),
            "timer-update" to Content.TimerUpdate(T0, 604_800),
            "sent-sync" to Content.SentSync(B, T0, """{"v":1,"kind":"text","timestamp":$T0,"body":"there"}"""),
            // MSGR-3.22-ANDROID: the own device's copy of a GROUP text; the iOS and desktop forms are decode-only.
            "sent-sync-group" to groupCopy,
            "sent-sync-group-ios" to groupCopy,
            "sent-sync-group-desktop" to groupCopy,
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
            // MSGR-6.14-ANDROID: iOS's (MSGR-6.12-IOS) group photo, byte for byte, sorted keys, caption included.
            "attachment-group" to
                Content.Attachment(
                    1_800_000_720_000,
                    listOf(
                        AttachmentPointer(
                            attachmentId = "0f8e2a64-5b3c-4d1e-9a7f-2c6b8d4e1a35",
                            key = filler(0x11, 32),
                            nonce = filler(0x33, 12),
                            digest = filler(0x22, 32),
                            size = 412_337,
                            contentType = "image/jpeg",
                            width = 2048,
                            height = 1536,
                        ),
                    ),
                    body = "Meeting notes",
                    groupId = "0f7a2b8e-6c1d-4f3a-9b2e-5d4c3b2a1f00",
                ),
            "text-mentions" to Content.Text(T0, "@Ines can you bring the minutes?", mentions = listOf(B)),
            // MSGR-5.12-ANDROID: the optional linkPreview, after mentions and before profileKey.
            "text-link-preview" to
                Content.Text(
                    T0,
                    "Agenda: $AGENDA_URL",
                    linkPreview = LinkPreview(AGENDA_URL, AGENDA_TITLE, AGENDA_DESC, THUMB),
                ),
            "text-link-preview-title-only" to
                Content.Text(T0, ORG_URL, linkPreview = LinkPreview(ORG_URL, title = "Example")),
            "text-link-preview-profile-key" to
                Content.Text(T0, ORG_URL, profileKey = PROFILE_KEY, linkPreview = LinkPreview(ORG_URL)),
            "text-link-preview-unknown-keys" to
                Content.Text(T0, ORG_URL, linkPreview = LinkPreview(ORG_URL, title = "Example")),
            "text-link-preview-invalid" to Content.Text(T0, "see $ORG_URL"),
            "group-key" to Content.GroupKey(GROUP, filler(0x55, 32), 3),
            "sender-key-distribution" to Content.SenderKeyDistribution(GROUP, filler(0x77, 48)),
            // MSGR-33.13-ANDROID: the disband contract's vector, byte for byte, in its sorted-key form.
            "group-disband" to Content.GroupDisband("00000000-0000-4000-8000-0000000000aa", 1_800_000_000_000),
            // MSGR-33.9-ANDROID: the screenshot-privacy vectors, byte-exact in their sorted-key form.
            "screenshot-policy" to Content.ScreenshotPolicy(1_800_000_000_000, blockScreenshotters = true),
            "screenshot-policy-off" to Content.ScreenshotPolicy(1_800_000_000_000, blockScreenshotters = false),
            "screenshot-lock" to Content.ScreenshotLock(1_800_000_000_000, locked = true),
            "text-block-screenshotters" to Content.Text(T0, "hi", blockScreenshotters = true),
            "screenshot-policy-without-flag" to Content.Unsupported("screenshotPolicy"),
            "screenshot-policy-non-boolean" to Content.Unsupported("screenshotPolicy"),
            "screenshot-lock-without-locked" to Content.Unsupported("screenshotLock"),
            "text-block-screenshotters-non-boolean" to Content.Text(T0, "hi"),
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
            // MSGR-18.4-ANDROID: the ticket's two account-state vectors, byte-exact, and one missing a required field.
            "nickname-sync-set" to Content.NicknameSync(1_767_225_600_000, PEER, "Mars"),
            "nickname-sync-remove" to Content.NicknameSync(1_767_225_660_000, PEER, ""),
            "nickname-sync-without-nickname" to Content.Unsupported("nicknameSync"),
            // MSGR-23.2-ANDROID: a text story and a group photo story, byte-exact, and two rejections.
            "story-text" to
                Content.Story(
                    1_767_225_600_000,
                    text = StoryText("Rally at noon", "#3E6B14", StoryFont.Display),
                    caption = "See you there",
                    linkUrl = "https://example.org/rally",
                ),
            "story-photo-group" to
                Content.Story(
                    1_767_225_600_000,
                    attachment =
                    AttachmentPointer(
                        attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
                        key = filler(0x11, 32),
                        nonce = filler(0x22, 12),
                        digest = filler(0x33, 32),
                        size = 48_213,
                        contentType = "image/jpeg",
                        width = 1080,
                        height = 1920,
                    ),
                    caption = "Tonight",
                    groupId = GROUP,
                ),
            // MSGR-23.5-ANDROID: iOS's (MSGR-23.6-IOS) story reply and reaction, byte for byte, sorted keys.
            "story-reply" to
                Content.Text(
                    1_767_312_000_000,
                    "Count me in",
                    storyContext = StoryContext(STORY_AUTHOR, 1_767_303_000_000),
                ),
            "story-reaction" to
                Content.Reaction(
                    1_767_303_000_000,
                    STORY_AUTHOR,
                    "❤️",
                    remove = false,
                    story = true,
                    timestamp = 1_767_312_001_000,
                ),
            "story-text-and-attachment" to Content.Unsupported("story"),
            "story-http-link" to Content.Unsupported("story"),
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

    /** MSGR-3.22-ANDROID: iOS's and desktop's group copies read as the same document Android writes. */
    @Test
    fun `the iOS and desktop group sent sync vectors decode to the group copy Android writes`() {
        val copies = vectors.filter { it.attributes["decode"] == "group-sent-sync" }

        val names = copies.map { it.name }.sorted()
        assertEquals(listOf("sent-sync-group-desktop", "sent-sync-group-ios"), names, "vectors")
        copies.forEach { vector ->
            val decoded = ContentCodec.decode(ContentCodec.pad(vector.json.toByteArray(Charsets.UTF_8)))
            val copy = decoded as? Content.GroupSentSync ?: error("${vector.name} decoded as $decoded")
            assertEquals(groupCopy.groupId, copy.groupId, "${vector.name} group")
            assertEquals(groupCopy.timestamp, copy.timestamp, "${vector.name} timestamp")
            // The nested document keeps the producer's key order, so it is compared as read, not as text.
            val nested = ContentCodec.decodeJson(copy.content)
            assertEquals(ContentCodec.decodeJson(groupCopy.content), nested, "${vector.name} nested")
        }
    }

    @Test
    fun `decode-only vectors read as Unsupported with their kind`() {
        val decodeOnly = vectors.filter { it.attributes["decode"] == "unsupported" }

        assertEquals(11, decodeOnly.size, "decode-only vectors: ${decodeOnly.map { it.name }}")
        decodeOnly.forEach { vector ->
            val decoded = ContentCodec.decode(ContentCodec.pad(vector.json.toByteArray(Charsets.UTF_8)))
            assertEquals(Content.Unsupported(vector.attributes["kind"]), decoded, "${vector.name} decoded as $decoded")
            assertEquals(expected[vector.name], decoded, "${vector.name} expectation")
        }
    }

    /**
     * MSGR-5.12-ANDROID: a document whose linkPreview carries unknown keys, or is invalid, still reads as its text —
     * the preview kept (unknown keys ignored) or dropped — never as Unsupported.
     */
    @Test
    fun `decode-to-text vectors read as their text, the preview kept or dropped, never Unsupported`() {
        val readable = vectors.filter { it.attributes["decode"] == "text" }

        assertEquals(
            listOf(
                "text-block-screenshotters-non-boolean",
                "text-link-preview-invalid",
                "text-link-preview-unknown-keys",
            ),
            readable.map { it.name }.sorted(),
            "decode-to-text vectors",
        )
        readable.forEach { vector ->
            val decoded = ContentCodec.decode(ContentCodec.pad(vector.json.toByteArray(Charsets.UTF_8)))
            assertEquals(expected[vector.name], decoded, "${vector.name} decoded as $decoded")
        }
    }

    /** MSGR-5.12-ANDROID: linkPreview sits after the body and before profileKey, so profileKey stays last. */
    @Test
    fun `link preview vectors place linkPreview before profileKey`() {
        val canonical = vectors.filter { it.name.startsWith("text-link-preview") && it.attributes["decode"] == null }

        assertEquals(3, canonical.size, "canonical link-preview vectors: ${canonical.map { it.name }}")
        canonical.forEach { vector ->
            val preview = vector.json.indexOf("\"linkPreview\":")
            assertTrue(preview > vector.json.indexOf("\"body\":"), "${vector.name}: linkPreview before body")
            val key = vector.json.indexOf("\"profileKey\":")
            assertTrue(key < 0 || key > preview, "${vector.name}: profileKey before linkPreview: ${vector.json}")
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

    /**
     * MSGR-23.2-ANDROID AC4: the story vectors decode to the row the receiver would store — exactly one face, the
     * pointer only for a photo — and the both-faces document is refused, so a receiver stores nothing for it.
     */
    @Test
    fun `story vectors carry exactly one face, and the both-faces one is refused`() {
        val stories = vectors.filter { it.name.startsWith("story-") }.filterNot { it.name in STORY_REPLY_VECTORS }

        assertEquals(
            listOf("story-http-link", "story-photo-group", "story-text", "story-text-and-attachment"),
            stories.map { it.name }.sorted(),
            "story vectors",
        )
        stories.filter { it.attributes["decode"] == null }.forEach { vector ->
            val story = ContentCodec.decodeJson(vector.json) as Content.Story
            assertTrue((story.text == null) != (story.attachment == null), "${vector.name} faces: $story")
        }
        val both = vectors.single { it.name == "story-text-and-attachment" }
        assertTrue("\"text\":" in both.json && "\"attachment\":" in both.json, "both faces: ${both.json}")
        assertEquals(Content.Unsupported("story"), ContentCodec.decodeJson(both.json), "both faces decoded")
    }

    /**
     * MSGR-23.5-ANDROID: iOS's two story vectors (copied byte for byte) survive this codec's read then write
     * unchanged — so a story reply / reaction this build sends is byte-identical to the producer's, field order
     * included.
     */
    @Test
    fun `story-reply and story-reaction decode and re-encode to exactly the iOS producer bytes`() {
        val story = vectors.filter { it.name in STORY_REPLY_VECTORS }

        assertEquals(listOf("story-reaction", "story-reply"), story.map { it.name }.sorted(), "story reply vectors")
        story.forEach { vector ->
            val reencoded = ContentCodec.encodeJson(ContentCodec.decodeJson(vector.json))
            assertEquals(vector.json, reencoded, "${vector.name} re-encodes as $reencoded")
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

        /** MSGR-5.12-ANDROID's preview vectors: the agenda link with its full card, and a bare https link. */
        const val AGENDA_URL = "https://example.com/agenda"
        const val AGENDA_TITLE = "Tenants meeting agenda"
        const val AGENDA_DESC = "Items for Thursday"
        const val ORG_URL = "https://example.org"
        val THUMB =
            AttachmentPointer(
                attachmentId = "3c2b1a0f-4e5d-4c6b-8a7f-6e5d4c3b2a19",
                key = filler(0x11, 32),
                nonce = filler(0x22, 12),
                digest = filler(0x33, 32),
                size = 18_432,
                contentType = "image/jpeg",
                width = 600,
                height = 315,
            )

        val FENCE = Regex("```json ([^\\n]*vector=[^\\n]*)\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
        const val T0 = 1_700_000_000_000L
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val CALL_ID = "9b1c2d3e-4f50-4a61-8b72-c3d4e5f60718"

        /** MSGR-23.5-ANDROID: iOS's story-reply / story-reaction vectors and the story author they name. */
        val STORY_REPLY_VECTORS = setOf("story-reply", "story-reaction")
        const val STORY_AUTHOR = "00000000-0000-4000-8000-000000000011"

        /** MSGR-18.4-ANDROID's vector peer. */
        const val PEER = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
    }
}
