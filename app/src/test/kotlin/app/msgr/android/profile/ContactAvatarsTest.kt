package app.msgr.android.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-2.14-ANDROID: the decoded-avatar cache is keyed by (account, fetchedAt). EncryptedAvatarStore writes one file
 * per account under a constant name, so an account-only key would keep the old picture after a refetch replaced the
 * file; these pin that a newer version decodes anew, that a late decode of an older version never replaces a newer one,
 * and that "no picture" is never cached. Strings stand in for bitmaps: the rules do not depend on the type, and a
 * string's length stands in for its decoded bytes. MSGR-11.52-ANDROID adds the byte budget and the header's
 * any-version seed.
 */
class ContactAvatarsTest {
    private val avatars = ContactAvatars(sizeOf = ::bytes)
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
        val small = ContactAvatars(capacity = 2, sizeOf = ::bytes)
        small.get("a", V1) { "a" }
        small.get("b", V1) { "b" }
        small.get("a", V1) { "a2" }

        small.get("c", V1) { "c" }

        assertEquals("a", small.peek("a", V1), "recently used a")
        assertNull(small.peek("b", V1), "least recently used b")
        assertEquals("c", small.peek("c", V1), "new c")
    }

    @Test
    fun `the byte budget evicts the least recently used account`() {
        val budgeted = ContactAvatars(maxBytes = 2 * TILE, sizeOf = ::bytes)
        budgeted.get("a", V1) { tile('a') }
        budgeted.get("b", V1) { tile('b') }
        budgeted.get("a", V1) { tile('x') }

        budgeted.get("c", V1) { tile('c') }

        assertEquals(tile('a'), budgeted.peek("a", V1), "recently used a: ${budgeted.peek("a", V1)}")
        assertNull(budgeted.peek("b", V1), "least recently used b over the byte budget")
        assertEquals(tile('c'), budgeted.peek("c", V1), "new c: ${budgeted.peek("c", V1)}")
    }

    @Test
    fun `a replaced version's bytes are released`() {
        val budgeted = ContactAvatars(maxBytes = 2 * TILE, sizeOf = ::bytes)
        budgeted.get("a", V1) { tile('1') }
        budgeted.get("a", V2) { tile('2') }

        budgeted.get("b", V1) { tile('b') }

        assertEquals(tile('2'), budgeted.peek("a", V2), "a's newer version: ${budgeted.peek("a", V2)}")
        assertEquals(tile('b'), budgeted.peek("b", V1), "b beside it: ${budgeted.peek("b", V1)}")
    }

    @Test
    fun `one avatar larger than the whole budget is still served and cached alone`() {
        val budgeted = ContactAvatars(maxBytes = TILE, sizeOf = ::bytes)
        budgeted.get("a", V1) { tile('a') }
        val huge = "h".repeat((3 * TILE).toInt())

        val served = budgeted.get("h", V1) { huge }

        assertEquals(huge.length, served?.length, "served oversized avatar length")
        assertEquals(huge, budgeted.peek("h", V1), "the oversized avatar stays cached")
        assertNull(budgeted.peek("a", V1), "a, evicted to make room")
    }

    @Test
    fun `the count capacity still bounds small entries under a large byte budget`() {
        val budgeted = ContactAvatars(capacity = 2, maxBytes = 100 * TILE, sizeOf = ::bytes)
        budgeted.get("a", V1) { "a" }
        budgeted.get("b", V1) { "b" }

        budgeted.get("c", V1) { "c" }

        assertNull(budgeted.peek("a", V1), "least recently used a beyond the capacity")
        assertEquals("b", budgeted.peek("b", V1), "b")
        assertEquals("c", budgeted.peek("c", V1), "c")
    }

    @Test
    fun `peekLatest returns the cached bitmap whatever its version`() {
        assertNull(avatars.peekLatest(PEER), "empty cache")

        avatars.get(PEER, V2) { "v2" }

        assertEquals("v2", avatars.peekLatest(PEER), "latest cached for the peer")
        assertNull(avatars.peekLatest("someone-else"), "another account")
        assertEquals(0, decodes, "decodes")
    }

    /**
     * MSGR-11.52 review: the default byte budget must not undercut the default count. Every tile decoded at the
     * display edge AvatarBitmaps uses, at ARGB_8888 like AvatarBitmaps.cache's sizer, a full capacity of accounts stays
     * cached, so a chat list of 64 pictured contacts keeps every cache hit.
     */
    @Test
    fun `a full capacity of display-size tiles fits the default byte budget`() {
        val defaults = ContactAvatars<Tile>(sizeOf = { it.edge.toLong() * it.edge * ARGB_BYTES })
        val accounts = (0 until ContactAvatars.DEFAULT_CAPACITY).map { "aci-$it" }
        accounts.forEach { aci -> defaults.get(aci, V1) { Tile(DECODED_EDGE) } }

        val kept = accounts.count { defaults.peek(it, V1) != null }

        assertEquals(
            ContactAvatars.DEFAULT_CAPACITY,
            kept,
            "accounts kept of ${accounts.size} at a $DECODED_EDGE px edge",
        )
    }

    private class Tile(
        val edge: Int,
    )

    private fun bytes(value: String): Long = value.length.toLong()

    private fun tile(fill: Char): String = fill.toString().repeat(TILE.toInt())

    private companion object {
        const val TILE = 10L
        const val ARGB_BYTES = 4L
        const val DECODED_EDGE = AvatarImage.DISPLAY_EDGE
        const val PEER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val V1 = 1_700_000_000_000L
        const val V2 = V1 + 3_600_000L
    }
}
