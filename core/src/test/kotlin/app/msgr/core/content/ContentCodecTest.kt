package app.msgr.core.content

import app.msgr.core.profile.ProfileKey
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ContentCodecTest {
    private fun json(content: Content): String = ContentCodec.encodeJson(content)

    @Test
    fun `every kind round-trips through the padded form`() {
        val documents =
            listOf(
                Content.Text(T0, "hi"),
                Content.Text(T0, "with quote", Quote(T0 - 1, ACI, "quoted"), expireTimerSeconds = 604_800),
                Content.Receipt(ReceiptType.Delivery, listOf(T0, T0 + 1)),
                Content.Receipt(ReceiptType.Read, listOf(T0)),
                Content.Typing(TypingAction.Started, T0),
                Content.Typing(TypingAction.Stopped, T0),
                Content.TimerUpdate(T0, 0),
                Content.SentSync(ACI, T0, json(Content.Text(T0, "there"))),
            )

        documents.forEach { content ->
            val padded = ContentCodec.encode(content)
            assertEquals(0, padded.size % 160, "${content::class.simpleName} padded to ${padded.size} bytes")
            val decoded = ContentCodec.decode(padded)
            assertEquals(content, decoded, "${content::class.simpleName} decoded as ${decoded::class.simpleName}")
        }
    }

    @Test
    fun `fields are written in table order, absent optionals omitted, without whitespace`() {
        assertEquals(
            """{"v":1,"kind":"text","timestamp":$T0,"body":"hi"}""",
            json(Content.Text(T0, "hi")),
            "plain text document",
        )
        assertEquals(
            """{"v":1,"kind":"text","timestamp":$T0,"body":"b",""" +
                """"quote":{"timestamp":5,"authorAci":"$ACI","text":"q"},""" +
                """"expireTimerSeconds":30}""",
            json(Content.Text(T0, "b", Quote(5, ACI, "q"), 30)),
            "text with every optional field",
        )
    }

    /** MSGR-22.1-ANDROID: typing's optional groupId — written last, absent for 1:1, and validated like groupKey's. */
    @Test
    fun `a group typing document carries groupId after timestamp and a 1-1 one does not`() {
        val group = Content.Typing(TypingAction.Started, T0, GROUP)

        assertEquals(
            """{"v":1,"kind":"typing","action":"started","timestamp":$T0,"groupId":"$GROUP"}""",
            json(group),
            "group typing document",
        )
        assertEquals(
            """{"v":1,"kind":"typing","action":"stopped","timestamp":$T0}""",
            json(Content.Typing(TypingAction.Stopped, T0)),
            "1:1 typing document",
        )
        assertEquals(group, ContentCodec.decode(ContentCodec.encode(group)), "group typing round trip")
        val absent = ContentCodec.decodeJson("""{"v":1,"kind":"typing","action":"started","timestamp":$T0}""")
        assertEquals(Content.Typing(TypingAction.Started, T0, null), absent, "absent groupId reads as 1:1")
    }

    @Test
    fun `a typing groupId that is not one safe id makes the document unreadable, never a 1-1 signal`() {
        listOf("\"../groups\"", "\"\"", "42", "null", "\"a/b\"").forEach { value ->
            val json = """{"v":1,"kind":"typing","action":"started","timestamp":$T0,"groupId":$value}"""
            val decoded = ContentCodec.decodeJson(json)
            assertEquals(Content.Unsupported("typing"), decoded, "groupId $value decoded as $decoded")
        }
    }

    @Test
    fun `slash is unescaped, non-ASCII is raw UTF-8, control characters use lowercase escapes`() {
        val encoded = json(Content.Text(T0, "a/b é \u0001\u001f\n\"\\"))

        assertTrue(encoded.contains(""""body":"a/b é \u0001\u001f\n\"\\""""), "body encoded as $encoded")
        val bytes = encoded.toByteArray(Charsets.UTF_8)
        assertTrue(bytes.size > encoded.length, "é was not written as raw UTF-8: $encoded")
    }

    @Test
    fun `padding reaches the next multiple of 160 and an exact multiple gets none`() {
        assertEquals(160, ContentCodec.pad(ByteArray(1) { 1 }).size, "1 byte")
        assertEquals(160, ContentCodec.pad(ByteArray(160) { 1 }).size, "160 bytes")
        assertEquals(320, ContentCodec.pad(ByteArray(161) { 1 }).size, "161 bytes")
        val padded = ContentCodec.pad("{}".toByteArray())
        assertTrue(padded.drop(2).all { it == 0.toByte() }, "padding is not all zero bytes")
        assertArrayEquals("{}".toByteArray(), ContentCodec.unpad(padded), "unpad did not strip the zeros")
    }

    @Test
    fun `unreadable documents become Unsupported, never an exception`() {
        val cases =
            mapOf(
                """{"v":1,"kind":"hologram","timestamp":1}""" to Content.Unsupported("hologram"),
                """{"v":2,"kind":"text","timestamp":1,"body":"x"}""" to Content.Unsupported("text"),
                """{"kind":"text","timestamp":1,"body":"x"}""" to Content.Unsupported("text"),
                """{"v":1,"kind":"text","timestamp":1}""" to Content.Unsupported("text"),
                """{"v":1,"kind":"text","timestamp":"1","body":"x"}""" to Content.Unsupported("text"),
                """{"v":1,"kind":"text","timestamp":1,"body":"x","quote":{"timestamp":1}}""" to
                    Content.Unsupported("text"),
                """{"v":1,"kind":"receipt","type":"seen","timestamps":[1]}""" to Content.Unsupported("receipt"),
                """{"v":1,"kind":"typing","action":"paused","timestamp":1}""" to Content.Unsupported("typing"),
                """{"v":1}""" to Content.Unsupported(null),
                """not json""" to Content.Unsupported(null),
                """[1,2]""" to Content.Unsupported(null),
            )

        cases.forEach { (document, expected) ->
            val decoded = ContentCodec.decode(ContentCodec.pad(document.toByteArray()))
            assertEquals(expected, decoded, "'$document' decoded as $decoded")
        }
        assertEquals(Content.Unsupported(null), ContentCodec.decode(ByteArray(0)), "empty plaintext")
    }

    @Test
    fun `unknown keys are ignored`() {
        val decoded = ContentCodec.decodeJson("""{"v":1,"kind":"text","timestamp":1,"body":"x","future":true}""")

        assertEquals(Content.Text(1, "x"), decoded, "decoded as $decoded")
    }

    @Test
    fun `an Unsupported document cannot be encoded`() {
        assertThrows<IllegalArgumentException>("encoded an Unsupported document") {
            ContentCodec.encode(Content.Unsupported("hologram"))
        }
    }

    @Test
    fun `toString never carries a body, quote or nested document`() {
        val texts =
            listOf(
                Content.Text(T0, "secret body", Quote(T0, ACI, "secret quote")).toString(),
                Content.SentSync(ACI, T0, json(Content.Text(T0, "secret body"))).toString(),
                Quote(T0, ACI, "secret quote").toString(),
            )

        texts.forEach { assertTrue("secret" !in it, "toString leaked content: $it") }
    }

    private fun pointer(
        fileName: String? = null,
        durationMs: Long? = null,
        viewOnce: Boolean = false,
    ) = AttachmentPointer(
        attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
        key = ByteArray(32) { it.toByte() },
        nonce = ByteArray(12) { (it + 100).toByte() },
        digest = ByteArray(32) { (it + 200).toByte() },
        size = 1_234,
        contentType = "application/pdf",
        fileName = fileName,
        durationMs = durationMs,
        viewOnce = viewOnce,
    )

    @Test
    fun `an attachment document round-trips every pointer field, optional ones included`() {
        val documents =
            listOf(
                Content.Attachment(T0, listOf(pointer(fileName = "Lease draft.pdf"))),
                Content.Attachment(T0, listOf(pointer(durationMs = 3_000).copy(contentType = "audio/mp4"))),
                Content.Attachment(
                    T0,
                    listOf(pointer(viewOnce = true).copy(contentType = "image/jpeg", width = 3, height = 4)),
                    expireTimerSeconds = 60,
                ),
                Content.Attachment(T0, listOf(pointer(), pointer().copy(attachmentId = "second"))),
            )

        documents.forEach { content ->
            val decoded = ContentCodec.decode(ContentCodec.encode(content))
            assertEquals(content, decoded, "${json(content)} decoded as $decoded")
        }
    }

    @Test
    fun `an attachment pointer is written in contract order with padded standard base64`() {
        val written = json(Content.Attachment(T0, listOf(pointer(fileName = "a/b.pdf", durationMs = 5))))
        val keys = Regex("\"([a-zA-Z]+)\":").findAll(written).map { it.groupValues[1] }.toList()

        assertEquals(
            listOf(
                "v", "kind", "timestamp", "attachments", "attachmentId", "key", "nonce", "digest", "size",
                "contentType", "fileName", "duration", "viewOnce",
            ),
            keys,
            "key order in $written",
        )
        val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        assertTrue("\"key\":\"$key\"" in written, "key is not padded standard base64: $written")
        assertTrue(key.endsWith("="), "the 32-byte key's base64 should be padded: $key")
    }

    @Test
    fun `an attachment document with a bad pointer reads as Unsupported attachment`() {
        val good = json(Content.Attachment(T0, listOf(pointer())))
        val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val broken =
            mapOf(
                "no attachments" to good.replace(Regex("\"attachments\":\\[.*]"), "\"attachments\":[]"),
                "short key" to good.replace(key, java.util.Base64.getEncoder().encodeToString(ByteArray(16))),
                "key not base64" to good.replace(key, "%%%not-base64%%%"),
                "viewOnce as a string" to good.replace("\"viewOnce\":false", "\"viewOnce\":\"false\""),
                "negative size" to good.replace("\"size\":1234", "\"size\":-1"),
                "missing contentType" to good.replace("\"contentType\":\"application/pdf\",", ""),
            )

        broken.forEach { (case, document) ->
            assertTrue(document != good, "$case: the fixture did not change the document")
            val decoded = ContentCodec.decodeJson(document)
            assertEquals(Content.Unsupported("attachment"), decoded, "$case: $document decoded as $decoded")
        }
    }

    @Test
    fun `an attachment id that is not a single safe path segment makes the document Unsupported`() {
        val good = json(Content.Attachment(T0, listOf(pointer())))
        val forged = listOf("../../keys/count?", "a/b", "id#frag", "id?x=1", "..", "", "x".repeat(129), "caf\u00e9")

        forged.forEach { id ->
            val document = good.replace("5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c", id)
            val decoded = ContentCodec.decodeJson(document)
            assertEquals(Content.Unsupported("attachment"), decoded, "id '$id': $document decoded as $decoded")
        }
    }

    @Test
    fun `an audio pointer larger than the voice cap is not a voice note`() {
        val voice = pointer(durationMs = 3_000).copy(contentType = AttachmentPointer.VOICE_CONTENT_TYPE)

        assertTrue(voice.copy(size = AttachmentPointer.MAX_VOICE_BYTES).isVoice, "a voice note at the cap")
        val oversized = voice.copy(size = AttachmentPointer.MAX_VOICE_BYTES + 1)
        assertTrue(!oversized.isVoice, "a ${oversized.size}-byte voice note is played from memory")
    }

    @Test
    fun `an attachment and its pointer never print a key, nonce, digest or file name`() {
        val content = Content.Attachment(T0, listOf(pointer(fileName = "secret plans.pdf")))
        val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val printed = listOf(content.toString(), content.attachments.single().toString())

        printed.forEach {
            assertTrue("secret" !in it && key !in it && "[B@" !in it, "toString leaked pointer data: $it")
        }
    }

    @Test
    fun `a profile key is written last as padded standard base64 and read back on text and attachment`() {
        val key = checkNotNull(ProfileKey.of(ByteArray(32) { 0x44 }))
        val text = Content.Text(T0, "hi", expireTimerSeconds = 60, profileKey = key)
        val attachment = Content.Attachment(T0, listOf(pointer()), profileKey = key)

        val written = json(text)
        assertTrue(
            written.endsWith(""","expireTimerSeconds":60,"profileKey":"${key.toBase64()}"}"""),
            "profileKey is not the last field: $written",
        )
        listOf(text, attachment).forEach { content ->
            val decoded = ContentCodec.decode(ContentCodec.encode(content))
            assertEquals(content, decoded, "${content::class.simpleName} decoded as $decoded")
        }
    }

    @Test
    fun `a malformed profile key is dropped and the message still reads`() {
        listOf("", "not base64!", "REREREREREREREREREREREREREREREREREREREREQ=", "AAAA").forEach { bad ->
            val document = """{"v":1,"kind":"text","timestamp":$T0,"body":"hi","profileKey":"$bad"}"""

            val decoded = ContentCodec.decodeJson(document)

            assertEquals(Content.Text(T0, "hi"), decoded, "profileKey '$bad' decoded as $decoded")
        }
        val numeric = ContentCodec.decodeJson("""{"v":1,"kind":"text","timestamp":$T0,"body":"hi","profileKey":7}""")
        assertEquals(Content.Text(T0, "hi"), numeric, "a numeric profileKey decoded as $numeric")
    }

    @Test
    fun `a document without a profile key decodes exactly as before`() {
        val decoded = ContentCodec.decodeJson("""{"v":1,"kind":"text","timestamp":$T0,"body":"hi"}""")

        assertEquals(null, (decoded as? Content.Text)?.profileKey, "decoded $decoded")
        assertEquals(Content.Text(T0, "hi"), decoded, "decoded $decoded")
    }

    @Test
    fun `a document carrying a profile key never prints it`() {
        val key = checkNotNull(ProfileKey.of(ByteArray(32) { 0x44 }))
        val printed = listOf(Content.Text(T0, "hi", profileKey = key).toString(), key.toString())

        printed.forEach { assertTrue(key.toBase64() !in it && "[B@" !in it, "toString leaked the profile key: $it") }
    }

    /** MSGR-6.2-ANDROID: the two group documents and the text's mentions. */
    @Test
    fun `groupKey, senderKeyDistribution and mentions round-trip, and print no key or message bytes`() {
        val key = ByteArray(32) { 0x55 }
        val documents =
            listOf(
                Content.GroupKey(GROUP, key, 3),
                Content.SenderKeyDistribution(GROUP, ByteArray(48) { 0x77 }),
                Content.Text(T0, "@Ines hi", mentions = listOf(ACI)),
            )

        documents.forEach { content ->
            assertEquals(content, ContentCodec.decode(ContentCodec.encode(content)), "${content::class.simpleName}")
            assertTrue("VVVV" !in content.toString() && "[B@" !in content.toString(), "toString leaked: $content")
        }
        assertEquals(Content.GroupKey(GROUP, key.copyOf(), 3), documents[0], "byte equality")
        assertEquals(documents[0].hashCode(), Content.GroupKey(GROUP, key.copyOf(), 3).hashCode(), "byte hash")
    }

    @Test
    fun `a group key that is not 32 bytes of base64, or a negative revision, is Unsupported`() {
        val key = "A".repeat(43) + "="
        listOf(
            """{"v":1,"kind":"groupKey","groupId":"$GROUP","key":"AAAA","revision":1}""",
            """{"v":1,"kind":"groupKey","groupId":"$GROUP","key":"not base64!","revision":1}""",
            """{"v":1,"kind":"groupKey","groupId":"$GROUP","key":"$key","revision":-1}""",
            """{"v":1,"kind":"groupKey","key":"$key","revision":1}""",
            """{"v":1,"kind":"senderKeyDistribution","groupId":"$GROUP","distributionMessage":""}""",
            """{"v":1,"kind":"senderKeyDistribution","groupId":"$GROUP"}""",
        ).forEach { document ->
            val decoded = ContentCodec.decodeJson(document)
            assertTrue(decoded is Content.Unsupported, "$document decoded as $decoded")
        }
    }

    /** A peer's groupId becomes a request path segment (GET /groups/{id}), so it must be exactly one safe segment. */
    @Test
    fun `a group document whose groupId is not one path segment is Unsupported`() {
        val key = "A".repeat(43) + "="
        listOf("../accounts", "g?x=1", "a/b", "", "a b").forEach { groupId ->
            listOf(
                """{"v":1,"kind":"groupKey","groupId":"$groupId","key":"$key","revision":1}""",
                """{"v":1,"kind":"senderKeyDistribution","groupId":"$groupId","distributionMessage":"d3d3"}""",
            ).forEach { document ->
                val decoded = ContentCodec.decodeJson(document)
                assertTrue(decoded is Content.Unsupported, "$document decoded as $decoded")
            }
        }
    }

    @Test
    fun `a mentions value that is not an array of strings is dropped and the text still reads`() {
        listOf("\"mentions\":\"$ACI\"", "\"mentions\":[1]", "\"mentions\":[null]").forEach { bad ->
            val decoded = ContentCodec.decodeJson("""{"v":1,"kind":"text","timestamp":$T0,"body":"hi",$bad}""")

            assertEquals(Content.Text(T0, "hi"), decoded, "mentions $bad decoded as $decoded")
        }
    }

    @Test
    fun `reaction, edit and pin round-trip and are written in table order`() {
        val reaction = Content.Reaction(T0, ACI, "\uD83D\uDC4D", remove = false)
        val edit = Content.Edit(T0, "fixed")
        val pin = Content.Pin(T0, ACI, unpin = true)

        listOf(reaction, edit, pin).forEach { content ->
            val decoded = ContentCodec.decode(ContentCodec.encode(content))
            assertEquals(content, decoded, "${content::class.simpleName} decoded as $decoded")
        }
        assertEquals(
            """{"v":1,"kind":"edit","targetTimestamp":$T0,"body":"fixed"}""",
            json(edit),
            "edit document",
        )
        assertEquals(
            """{"v":1,"kind":"pin","targetTimestamp":$T0,"targetAuthorAci":"$ACI","unpin":true}""",
            json(pin),
            "pin document",
        )
    }

    @Test
    fun `a reaction, edit or pin with a missing or mistyped field reads as Unsupported of its kind`() {
        val reaction = """{"v":1,"kind":"reaction","targetTimestamp":$T0,"targetAuthorAci":"$ACI""""
        val pin = """{"v":1,"kind":"pin","targetTimestamp":$T0"""
        val bad =
            mapOf(
                """$reaction,"emoji":"x"}""" to "reaction",
                """$reaction,"emoji":"","remove":false}""" to "reaction",
                """$reaction,"emoji":"x","remove":"no"}""" to "reaction",
                """{"v":1,"kind":"edit","timestamp":$T0,"body":"x"}""" to "edit",
                """{"v":1,"kind":"edit","targetTimestamp":$T0}""" to "edit",
                """$pin,"targetAuthorAci":"$ACI","unpin":1}""" to "pin",
                """$pin,"unpin":false}""" to "pin",
            )

        bad.forEach { (document, kind) ->
            val decoded = ContentCodec.decodeJson(document)
            assertEquals(Content.Unsupported(kind), decoded, "$document decoded as $decoded")
        }
    }

    @Test
    fun `a reaction or edit never prints its emoji or body`() {
        val printed =
            listOf(Content.Reaction(T0, ACI, "\uD83D\uDC4D").toString(), Content.Edit(T0, "secret").toString())

        printed.forEach { assertTrue("\uD83D\uDC4D" !in it && "secret" !in it, "toString leaked content: $it") }
    }

    @Test
    fun `every call message type round-trips and is written in table order`() {
        val candidate = IceCandidate("audio", 1, "candidate:1 1 udp 2122260223 192.0.2.7 50000 typ host")
        val candidates = listOf(candidate, candidate.copy(sdpMLineIndex = 0))
        val documents =
            listOf(
                Content.Call("c1", CallMessageType.Offer, sdp = "v=0\r\n", video = true),
                Content.Call("c1", CallMessageType.Answer, sdp = "v=0\r\n", video = true),
                Content.Call("c1", CallMessageType.Ice, candidates = candidates),
                Content.Call("c1", CallMessageType.Hangup, reason = CallEndReason.Declined),
                Content.Call("c1", CallMessageType.Hangup),
                Content.Call("c1", CallMessageType.Busy, video = true),
            )

        documents.forEach { content ->
            val decoded = ContentCodec.decode(ContentCodec.encode(content))
            assertEquals(content, decoded, "${json(content)} decoded as $decoded")
        }
        val written = json(Content.Call("c1", CallMessageType.Hangup, reason = CallEndReason.Failed))
        assertEquals("""{"v":1,"kind":"call","callId":"c1","type":"hangup","video":false,"reason":"failed"}""", written)
    }

    @Test
    fun `a call document missing what its type needs reads as Unsupported call`() {
        val head = """{"v":1,"kind":"call","callId":"c1""""
        val bad =
            listOf(
                """$head,"type":"answer","video":false}""",
                """$head,"type":"answer","sdp":"","video":false}""",
                """$head,"type":"ice","video":false}""",
                """$head,"type":"ice","candidates":[],"video":false}""",
                """$head,"type":"ice","candidates":[{"sdpMid":"0","candidate":"c"}],"video":false}""",
                """$head,"type":"ring","video":false}""",
                """$head,"type":"hangup","video":"false"}""",
                """$head,"type":"hangup"}""",
                """$head,"type":"hangup","video":false,"reason":"bored"}""",
                """{"v":1,"kind":"call","callId":"","type":"busy","video":false}""",
                """{"v":1,"kind":"call","callId":"${"x".repeat(129)}","type":"busy","video":false}""",
            )

        bad.forEach { document ->
            val decoded = ContentCodec.decodeJson(document)
            assertEquals(Content.Unsupported("call"), decoded, "$document decoded as $decoded")
        }
    }

    @Test
    fun `a call document never prints its SDP or candidates`() {
        val sdp = "v=0\r\nc=IN IP4 198.51.100.7\r\na=fingerprint:sha-256 AB:CD\r\n"
        val candidate = IceCandidate("0", 0, "candidate:1 1 udp 1 198.51.100.7 5000 typ srflx")
        val printed =
            listOf(
                Content.Call("c1", CallMessageType.Offer, sdp = sdp).toString(),
                Content.Call("c1", CallMessageType.Ice, candidates = listOf(candidate)).toString(),
                candidate.toString(),
            )

        printed.forEach { assertTrue("198.51.100.7" !in it && "fingerprint" !in it, "toString leaked: $it") }
    }

    private companion object {
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val T0 = 1_700_000_000_000L
        const val ACI = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
    }
}
