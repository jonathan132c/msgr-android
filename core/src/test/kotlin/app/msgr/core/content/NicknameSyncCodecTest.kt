package app.msgr.core.content

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * MSGR-18.4-ANDROID AC1: the `nicknameSync` account-state kind. The ticket's two vectors encode to exactly their bytes
 * and decode back to the same peer, timestamp and nickname ("" = removed); a document missing — or nulling — any field
 * is rejected (Unsupported, the codec's rejection), as is a peerAci that is not a lowercase UUID or a nickname outside
 * 1-32 trimmed user-perceived characters.
 */
class NicknameSyncCodecTest {
    @Test
    fun `the set vector encodes byte for byte and decodes to the same peer, timestamp and nickname`() {
        val encoded = ContentCodec.encodeJson(SET)

        assertArrayEquals(SET_JSON.toByteArray(Charsets.UTF_8), encoded.toByteArray(Charsets.UTF_8), "set: $encoded")
        val decoded = ContentCodec.decode(ContentCodec.encode(SET)) as? Content.NicknameSync
        assertEquals(PEER, decoded?.peerAci, "peer of $decoded")
        assertEquals(1_767_225_600_000, decoded?.timestamp, "timestamp of $decoded")
        assertEquals("Mars", decoded?.nickname, "nickname of $decoded")
        assertFalse(decoded?.removed ?: true, "a set nickname read as removed")
    }

    @Test
    fun `the remove vector encodes byte for byte and decodes with an empty nickname meaning removed`() {
        val encoded = ContentCodec.encodeJson(REMOVE)

        assertArrayEquals(REMOVE_JSON.toByteArray(Charsets.UTF_8), encoded.toByteArray(Charsets.UTF_8), "remove")
        val decoded = ContentCodec.decodeJson(REMOVE_JSON)
        assertEquals(REMOVE, decoded, "decoded $decoded")
        assertEquals(true, (decoded as? Content.NicknameSync)?.removed, "removed flag of $decoded")
    }

    @Test
    fun `a document missing any one of its fields is rejected`() {
        listOf("v", "kind", "timestamp", "peerAci", "nickname").forEach { key ->
            val document = Json.parseToJsonElement(SET_JSON).jsonObject
            val without = JsonObject(document - key).toString()

            val decoded = ContentCodec.decodeJson(without)

            assertEquals(Content.Unsupported::class, decoded::class, "without $key: $decoded")
        }
    }

    @Test
    fun `a document with any field set to null is rejected`() {
        listOf("timestamp", "peerAci", "nickname").forEach { key ->
            val document = Json.parseToJsonElement(SET_JSON).jsonObject
            val nulled = JsonObject(document + (key to JsonNull)).toString()

            assertEquals(Content.Unsupported(KIND), ContentCodec.decodeJson(nulled), "$key = null")
        }
    }

    @Test
    fun `a peerAci that is not a lowercase UUID is rejected`() {
        listOf(PEER.uppercase(), "not-an-aci", "", "0f8c2a4e6b1d4f3a9c7e2d5b8a1e4f60").forEach { aci ->
            val json = SET_JSON.replace(PEER, aci)

            assertEquals(Content.Unsupported(KIND), ContentCodec.decodeJson(json), "peerAci '$aci'")
        }
    }

    @Test
    fun `32 user-perceived characters are accepted and 33 are rejected`() {
        val accepted = ContentCodec.decodeJson(SET_JSON.replace("\"Mars\"", "\"${"m".repeat(32)}\""))
        val rejected = ContentCodec.decodeJson(SET_JSON.replace("\"Mars\"", "\"${"m".repeat(33)}\""))
        // Two-UTF-16-unit emoji count once each: 32 of them are 64 chars but 32 characters.
        val emoji = ContentCodec.decodeJson(SET_JSON.replace("\"Mars\"", "\"${"🙂".repeat(32)}\""))

        assertEquals(32, (accepted as? Content.NicknameSync)?.nickname?.length, "32 characters: $accepted")
        assertEquals(Content.Unsupported(KIND), rejected, "33 characters")
        assertEquals(64, (emoji as? Content.NicknameSync)?.nickname?.length, "32 emoji: $emoji")
    }

    @Test
    fun `an untrimmed or whitespace-only nickname is rejected`() {
        listOf(" Mars", "Mars ", "   ").forEach { nickname ->
            val json = SET_JSON.replace("\"Mars\"", "\"$nickname\"")

            assertEquals(Content.Unsupported(KIND), ContentCodec.decodeJson(json), "nickname '$nickname'")
        }
    }

    @Test
    fun `a document outside the rules cannot be encoded`() {
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.encode(SET.copy(peerAci = PEER.uppercase())) }
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.encode(SET.copy(nickname = " Mars")) }
    }

    @Test
    fun `toString never prints the nickname or the peer`() {
        val printed = SET.toString()

        assertFalse("Mars" in printed || PEER in printed, "toString: $printed")
    }

    private companion object {
        const val KIND = "nicknameSync"
        const val PEER = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
        const val SET_JSON =
            """{"v":1,"kind":"nicknameSync","timestamp":1767225600000,"peerAci":"$PEER","nickname":"Mars"}"""
        const val REMOVE_JSON =
            """{"v":1,"kind":"nicknameSync","timestamp":1767225660000,"peerAci":"$PEER","nickname":""}"""
        val SET = Content.NicknameSync(1_767_225_600_000, PEER, "Mars")
        val REMOVE = Content.NicknameSync(1_767_225_660_000, PEER, "")
    }
}
