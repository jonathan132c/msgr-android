package app.msgr.core.store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import org.signal.libsignal.protocol.state.IdentityKeyStore.IdentityChange

class TofuIdentityTest {
    private val alice1 = SignalProtocolAddress("alice", 1)
    private val key1: IdentityKey = IdentityKeyPair.generate().publicKey
    private val key2: IdentityKey = IdentityKeyPair.generate().publicKey

    private fun store() = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), 4242)

    @Test
    fun `a first-seen identity is trusted for sending and saved`() {
        val store = store()

        assertTrue(store.isTrustedIdentity(alice1, key1, Direction.SENDING), "first sight of alice.1 was refused")
        assertEquals(key1, store.getIdentity(alice1), "first-seen key was not saved: ${store.getIdentity(alice1)}")
        assertFalse(store.isFlagged(alice1), "a first-seen key must not be flagged")
    }

    @Test
    fun `a changed key is refused for sending, accepted but flagged for receiving, and trusted again once saved`() {
        val store = store()
        assertTrue(store.isTrustedIdentity(alice1, key1, Direction.SENDING), "first sight of alice.1 was refused")

        assertFalse(store.isTrustedIdentity(alice1, key2, Direction.SENDING), "changed key2 was trusted for SENDING")
        assertTrue(store.isTrustedIdentity(alice1, key2, Direction.RECEIVING), "changed key2 was refused for RECEIVING")
        assertTrue(store.isFlagged(alice1), "accepting key2 for RECEIVING did not flag alice.1")
        assertFalse(
            store.isTrustedIdentity(alice1, key2, Direction.SENDING),
            "flagged key2 became trusted for SENDING without saveIdentity",
        )

        val change = store.saveIdentity(alice1, key2)

        assertTrue(store.isTrustedIdentity(alice1, key2, Direction.SENDING), "key2 still refused after saveIdentity")
        assertFalse(store.isFlagged(alice1), "alice.1 still flagged after saveIdentity(key2)")
        assertEquals(key2, store.getIdentity(alice1), "saved identity is ${store.getIdentity(alice1)}")
        assertEquals(
            IdentityChange.NEW_OR_UNCHANGED,
            change,
            "saveIdentity of the already-recorded key2 returned $change",
        )
    }

    @Test
    fun `saving a different key over a trusted one reports the replacement`() {
        val store = store()
        store.saveIdentity(alice1, key1)

        val change = store.saveIdentity(alice1, key2)

        assertEquals(IdentityChange.REPLACED_EXISTING, change, "replacing key1 with key2 returned $change")
        assertFalse(store.isTrustedIdentity(alice1, key1, Direction.SENDING), "the replaced key1 is still trusted")
    }

    @Test
    fun `the policy never asks to write for a known key`() {
        val stored = StoredIdentity(key1.serialize(), trusted = true)

        Direction.entries.forEach { direction ->
            val decision = TofuTrustPolicy.decide(stored, key1.serialize(), direction)
            assertEquals(TofuDecision(trusted = true, write = null), decision, "known key, $direction: $decision")
        }
    }
}
