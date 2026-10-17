package app.msgr.core.groups

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.security.SecureRandom

/**
 * MSGR-6.2-ANDROID: the group-state contract (docs/content-schema.md "Group state"): the canonical JSON, AES-256-GCM as
 * `nonce ‖ ciphertext ‖ tag` under the group key, and every way a sealed state can fail to open.
 */
class GroupStateCipherTest {
    private val state = GroupState("Tenants Union", "Building updates and meeting notes", timerSeconds = 2_419_200)
    private val key = ByteArray(GroupStateCipher.KEY_BYTES) { 0x55 }

    @Test
    fun `the state JSON is the documented canonical form, and the avatar id is omitted when absent`() {
        assertEquals(
            """{"name":"Tenants Union","description":"Building updates and meeting notes","timerSeconds":2419200}""",
            GroupStateCipher.encodeJson(state),
            "canonical JSON",
        )
        assertEquals(
            """{"name":"N","description":"","avatarAttachmentId":"att-1","timerSeconds":0}""",
            GroupStateCipher.encodeJson(GroupState("N", avatarAttachmentId = "att-1")),
            "with an avatar",
        )
    }

    @Test
    fun `seal then open round-trips, and the sealed bytes are nonce plus ciphertext plus tag`() {
        val sealed = GroupStateCipher.seal(state, key, SecureRandom())

        assertEquals(12 + GroupStateCipher.encodeJson(state).toByteArray().size + 16, sealed.size, "sealed length")
        assertEquals(state, GroupStateCipher.open(sealed, key), "opened state")
    }

    @Test
    fun `a wrong key, a flipped byte, a short blob or a non-state plaintext do not open`() {
        val sealed = GroupStateCipher.seal(state, key)
        val flipped = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }

        assertNull(GroupStateCipher.open(sealed, ByteArray(GroupStateCipher.KEY_BYTES)), "the wrong key")
        assertNull(GroupStateCipher.open(flipped, key), "a flipped tag byte")
        assertNull(GroupStateCipher.open(sealed.copyOf(20), key), "a truncated blob")
        assertNull(GroupStateCipher.open(sealed, ByteArray(16)), "a short key")
        assertNull(GroupStateCipher.decodeJson("""{"description":"x"}"""), "no name")
        assertNull(GroupStateCipher.decodeJson("""{"name":"x","timerSeconds":-1}"""), "a negative timer")
        assertNull(GroupStateCipher.decodeJson("not json"), "not JSON")
        assertEquals(GroupState("x"), GroupStateCipher.decodeJson("""{"name":"x","extra":true}"""), "unknown keys")
    }

    @Test
    fun `the iOS cross-check vector opens to the documented state`() {
        val sealed = hex(VECTOR_SEALED)

        assertEquals(state, GroupStateCipher.open(sealed, key), "the vector")
    }

    private fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        /** docs/content-schema.md "Group state" vector: the state above under 32 x 0x55 with a nonce of 12 x 0x66. */
        const val VECTOR_SEALED =
            "666666666666666666666666449fd03318790b73e23d756bc6c68a110f61053b521a836445effa1743bd1664416d12fedb1d" +
                "b8e5658809a9dd8f3c5f3d99b53b959f8ba1cf796c9646a13ef7cad6f4cfaecff617d315fba63590233c0f1199dbf60a" +
                "189e17cf20b3335249af5d5b0afff32c61b6281ba14cedd537270643"
    }
}
