package app.msgr.core.store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import org.signal.libsignal.protocol.state.IdentityKeyStore.IdentityChange
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord

class TofuIdentityTest {
    private val alice1 = SignalProtocolAddress("alice", 1)
    private val key1: IdentityKey = IdentityKeyPair.generate().publicKey
    private val key2: IdentityKey = IdentityKeyPair.generate().publicKey

    private val bobAddress = SignalProtocolAddress("bob", 1)

    private fun store() = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), 4242)

    @Test
    fun `a first-seen identity is trusted for sending and saved`() {
        val store = store()

        assertTrue(store.isTrustedIdentity(alice1, key1, Direction.SENDING), "first sight of alice.1 was refused")
        assertEquals(key1, store.getIdentity(alice1), "first-seen key was not saved: ${store.getIdentity(alice1)}")
        assertFalse(store.isFlagged(alice1), "a first-seen key must not be flagged")
    }

    @Test
    fun `saveIdentity keeps a changed key flagged and refused for sending`() {
        val store = store()
        assertTrue(store.isTrustedIdentity(alice1, key1, Direction.SENDING), "first sight of alice.1 was refused")

        assertFalse(store.isTrustedIdentity(alice1, key2, Direction.SENDING), "changed key2 was trusted for SENDING")
        assertTrue(store.isTrustedIdentity(alice1, key2, Direction.RECEIVING), "changed key2 was refused for RECEIVING")
        assertTrue(store.isFlagged(alice1), "accepting key2 for RECEIVING did not flag alice.1")

        // libsignal's own call after a successful decrypt: NOT the user confirming the key.
        store.saveIdentity(alice1, key2)

        assertFalse(
            store.isTrustedIdentity(alice1, key2, Direction.SENDING),
            "saveIdentity made key2 trusted for SENDING",
        )
        assertTrue(store.isFlagged(alice1), "saveIdentity(key2) cleared alice.1's flag")
        assertEquals(key2, store.getIdentity(alice1), "saved identity is ${store.getIdentity(alice1)}")

        store.confirmIdentity(alice1, key2)

        assertTrue(store.isTrustedIdentity(alice1, key2, Direction.SENDING), "key2 still refused after confirmIdentity")
        assertFalse(store.isFlagged(alice1), "alice.1 still flagged after confirmIdentity(key2)")
    }

    @Test
    fun `decrypting a changed-key pre-key message leaves sending refused`() {
        val bobIdentity = IdentityKeyPair.generate()
        val bob = TofuInMemorySignalProtocolStore(bobIdentity, BOB_REGISTRATION_ID)
        assertTrue(bob.isTrustedIdentity(alice1, key1, Direction.SENDING), "first sight of alice.1 was refused")

        // alice reinstalls: a new identity key pair, a new session built from bob's bundle.
        val aliceIdentity = IdentityKeyPair.generate()
        val alice = TofuInMemorySignalProtocolStore(aliceIdentity, ALICE_REGISTRATION_ID)
        SessionBuilder(alice, bobAddress).process(bob.publishBundle(bobIdentity))
        val ciphertext = SessionCipher(alice, bobAddress).encrypt("hi bob".toByteArray())
        assertEquals(CiphertextMessage.PREKEY_TYPE, ciphertext.type, "first message type is ${ciphertext.type}")

        val plaintext = SessionCipher(bob, alice1).decrypt(PreKeySignalMessage(ciphertext.serialize()))

        assertEquals("hi bob", String(plaintext), "decrypted to '${String(plaintext)}'")
        assertEquals(aliceIdentity.publicKey, bob.getIdentity(alice1), "bob's record for alice.1 after decrypt")
        assertFalse(
            bob.isTrustedIdentity(alice1, aliceIdentity.publicKey, Direction.SENDING),
            "a changed key became trusted for SENDING through libsignal's decrypt path",
        )
        assertTrue(bob.isFlagged(alice1), "alice.1 is not flagged after decrypting a changed-key message")
    }

    @Test
    fun `saving a different key over a trusted one reports the replacement`() {
        val store = store()
        store.saveIdentity(alice1, key1)

        val change = store.saveIdentity(alice1, key2)

        assertEquals(IdentityChange.REPLACED_EXISTING, change, "replacing key1 with key2 returned $change")
        assertFalse(store.isTrustedIdentity(alice1, key1, Direction.SENDING), "the replaced key1 is still trusted")
        assertFalse(store.isTrustedIdentity(alice1, key2, Direction.SENDING), "unconfirmed key2 is trusted for SENDING")
        assertTrue(store.isFlagged(alice1), "a key replaced through saveIdentity is not flagged")
    }

    private fun TofuInMemorySignalProtocolStore.publishBundle(identity: IdentityKeyPair): PreKeyBundle {
        val now = System.currentTimeMillis()
        val preKey = PreKeyRecord(1, ECKeyPair.generate())
        val signedPair = ECKeyPair.generate()
        val signedSignature = identity.privateKey.calculateSignature(signedPair.publicKey.serialize())
        val kyberPair = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val kyberSignature = identity.privateKey.calculateSignature(kyberPair.publicKey.serialize())
        storePreKey(1, preKey)
        storeSignedPreKey(1, SignedPreKeyRecord(1, now, signedPair, signedSignature))
        storeKyberPreKey(1, KyberPreKeyRecord(1, now, kyberPair, kyberSignature))
        return PreKeyBundle(
            BOB_REGISTRATION_ID,
            bobAddress.deviceId,
            1,
            preKey.keyPair.publicKey,
            1,
            signedPair.publicKey,
            signedSignature,
            identity.publicKey,
            1,
            kyberPair.publicKey,
            kyberSignature,
        )
    }

    @Test
    fun `the policy never asks to write for a known key`() {
        val stored = StoredIdentity(key1.serialize(), trusted = true)

        Direction.entries.forEach { direction ->
            val decision = TofuTrustPolicy.decide(stored, key1.serialize(), direction)
            assertEquals(TofuDecision(trusted = true, write = null), decision, "known key, $direction: $decision")
        }
    }

    private companion object {
        const val ALICE_REGISTRATION_ID = 1111
        const val BOB_REGISTRATION_ID = 2222
    }
}
