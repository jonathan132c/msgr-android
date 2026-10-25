package app.msgr.android.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-2.14-ANDROID: the decoded-avatar cache is keyed by (account, fetchedAt). EncryptedAvatarStore writes one file
 * per account under a constant name, so an account-only key would keep the old picture after a refetch replaced the
 * file; these pin that a newer version decodes anew, that a late decode of an older version never replaces a newer one,
 * and that "no picture" is never cached. Strings stand in for bitmaps: the rules do not depend on the type.
 */
class ContactAvatarsTest {
    private val avatars = ContactAvatars<String>()
    private var decodes = 0

    private fun decoder(value: String?): () -> String? = {
        decodes++
        value
    }

    @Test
    fun `the same version is decoded once and then served from the cache`() {
        val first = avatars.get(PEER, V1, decoder("v1"))
        val second = avatars.get(PEER, V1, decoder("other"))

        assertEquals("v1", first, "first get")
        assertEquals("v1", second, "second get")
        assertEquals(1, decodes, "decodes")
    }

    @Test
    fun `a newer fetchedAt drops the old bitmap and decodes the replaced file`() {
        avatars.get(PEER, V1, decoder("v1"))

        val after = avatars.get(PEER, V2, decoder("v2"))

        assertEquals("v2", after, "avatar after the refetch")
        assertNull(avatars.peek(PEER, V1), "the old version is still cached")
        assertEquals("v2", avatars.peek(PEER, V2), "cached version")
    }

    @Test
    fun `a late decode of an older version never replaces the newer one`() {
        avatars.get(PEER, V2, decoder("v2"))

        val late = avatars.get(PEER, V1, decoder("v1"))

        assertEquals("v1", late, "the late caller still gets what it decoded")
        assertEquals("v2", avatars.peek(PEER, V2), "cache after the late decode")
    }

    @Test
    fun `no picture is never cached, so a later file is decoded`() {
        assertNull(avatars.get(PEER, V1, decoder(null)), "missing file")

        assertEquals("v1", avatars.get(PEER, V1, decoder("v1")), "once the file exists")
        assertEquals(2, decodes, "decodes")
    }

    @Test
    fun `the least recently used account leaves first at capacity`() {
        val small = ContactAvatars<String>(capacity = 2)
        small.get("a", V1) { "a" }
        small.get("b", V1) { "b" }
        small.get("a", V1) { "a2" }

        small.get("c", V1) { "c" }

        assertEquals("a", small.peek("a", V1), "recently used a")
        assertNull(small.peek("b", V1), "least recently used b")
        assertEquals("c", small.peek("c", V1), "new c")
    }

    private companion object {
        const val PEER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val V1 = 1_700_000_000_000L
        const val V2 = V1 + 3_600_000L
    }
}
