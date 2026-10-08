package app.msgr.core.store

import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.groups.GroupCipher
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SenderKeyDistributionMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.protocol.util.KeyHelper
import java.util.UUID

/**
 * The protocol-store CONTRACT (MSGR-3.3-ANDROID): what any msgr SignalProtocolStore must do for libsignal's
 * SessionBuilder/SessionCipher and GroupSessionBuilder/GroupCipher to work over it. An abstract JUnit 5 class —
 * :core runs it against [TofuInMemorySignalProtocolStore], and :app's androidTest runs the SAME methods against
 * SqlCipherProtocolStore from a JUnit 4 subclass that re-annotates each override (devices run JUnit 4).
 *
 * Shaped for both runners on purpose: every contract method is `open` so a JUnit 4 subclass can re-annotate it,
 * names are camelCase because D8 rejects spaces in method names below API 30 (minSdk is 26), and assertions are
 * plain `check`s carrying the actual values so no JUnit 5 class is needed at runtime on a device.
 */
abstract class ProtocolStoreContractTest {
    /** A fresh, empty store for one party, seeded with [identity] and [registrationId]. */
    protected abstract fun newStore(
        identity: IdentityKeyPair,
        registrationId: Int,
    ): SignalProtocolStore

    /**
     * A NEW store instance over the same persisted state as [store] — what a process restart yields. Stores with
     * no persistence return [store] itself.
     */
    protected open fun reopen(store: SignalProtocolStore): SignalProtocolStore = store

    @Test
    open fun storeReturnsTheIdentityAndRegistrationIdItWasSeededWith() {
        val identity = IdentityKeyPair.generate()
        val store = newStore(identity, REGISTRATION_ID)

        check(store.identityKeyPair.serialize().contentEquals(identity.serialize())) {
            "identity key pair differs from the seeded one (public ${store.identityKeyPair.publicKey.fingerprint})"
        }
        check(store.localRegistrationId == REGISTRATION_ID) {
            "localRegistrationId is ${store.localRegistrationId}, expected $REGISTRATION_ID"
        }
    }

    @Test
    open fun twoPartiesEstablishASessionFromAPreKeyBundleAndRoundTripThreeMessagesEachWay() {
        val (alice, bob) = parties()
        val bundle = bob.publishBundle(preKeyId = 31, signedPreKeyId = 7, kyberPreKeyId = 11)
        SessionBuilder(alice.store, bob.address).process(bundle)

        roundTrip(alice, bob, count = 3)
        roundTrip(bob, alice, count = 3)

        check(alice.store.containsSession(bob.address)) { "alice has no session with ${bob.address}" }
        check(bob.store.containsSession(alice.address)) { "bob has no session with ${alice.address}" }
        check(alice.store.getSubDeviceSessions(bob.address.name).isEmpty()) {
            "device 1 is not a sub-device, got ${alice.store.getSubDeviceSessions(bob.address.name)}"
        }
    }

    @Test
    open fun aSessionSurvivesAFreshStoreInstance() {
        val (alice, bob) = parties()
        val bundle = bob.publishBundle(preKeyId = 1, signedPreKeyId = 1, kyberPreKeyId = 1)
        SessionBuilder(alice.store, bob.address).process(bundle)
        roundTrip(alice, bob, count = 1)
        roundTrip(bob, alice, count = 1)
        val written = alice.store.loadSession(bob.address).serialize()

        val reopenedAlice = alice.copy(store = reopen(alice.store))
        val reopenedBob = bob.copy(store = reopen(bob.store))

        val reloaded = reopenedAlice.store.loadSession(bob.address).serialize()
        check(reloaded.contentEquals(written)) {
            "reloaded session is ${reloaded.size} bytes and differs from the ${written.size} written"
        }
        roundTrip(reopenedAlice, reopenedBob, count = 3)
        roundTrip(reopenedBob, reopenedAlice, count = 3)
    }

    @Test
    open fun theFirstPreKeyMessageConsumesTheOneTimePreKeyButNotTheSignedPreKey() {
        val (alice, bob) = parties()
        val bundle = bob.publishBundle(preKeyId = 42, signedPreKeyId = 5, kyberPreKeyId = 9)
        check(bob.store.containsPreKey(42)) { "pre-key 42 was not stored" }

        SessionBuilder(alice.store, bob.address).process(bundle)
        roundTrip(alice, bob, count = 1)

        check(!bob.store.containsPreKey(42)) { "one-time pre-key 42 is still present after its pre-key message" }
        val consumed = runCatching { bob.store.loadPreKey(42) }.exceptionOrNull()
        check(consumed is InvalidKeyIdException) { "loadPreKey(42) after consumption threw $consumed" }
        check(bob.store.containsSignedPreKey(5)) { "signed pre-key 5 must outlive a pre-key message" }
    }

    @Test
    open fun signedPreKeyRotationKeepsExistingSessionsAndServesNewOnesFromTheNewKey() {
        val (alice, bob) = parties()
        val bundle = bob.publishBundle(preKeyId = 1, signedPreKeyId = 1, kyberPreKeyId = 1)
        SessionBuilder(alice.store, bob.address).process(bundle)
        roundTrip(alice, bob, count = 1)

        // Rotate: publish signed pre-key 2, then retire 1.
        val carolBundleFromRotatedKey = bob.publishBundle(preKeyId = 2, signedPreKeyId = 2, kyberPreKeyId = 2)
        bob.store.removeSignedPreKey(1)

        val ids = bob.store.loadSignedPreKeys().map { it.id }
        check(ids == listOf(2)) { "signed pre-keys after rotation are $ids, expected [2]" }
        val retired = runCatching { bob.store.loadSignedPreKey(1) }.exceptionOrNull()
        check(retired is InvalidKeyIdException) { "loadSignedPreKey(1) after removal threw $retired" }

        roundTrip(bob, alice, count = 3)
        roundTrip(alice, bob, count = 3)

        val carol = party("carol")
        SessionBuilder(carol.store, bob.address).process(carolBundleFromRotatedKey)
        roundTrip(carol, bob, count = 3)
        roundTrip(bob, carol, count = 3)
    }

    @Test
    open fun senderKeysRoundTripThreeGroupMessages() {
        val (alice, bob) = parties()
        val distributionId = UUID.randomUUID()
        val distribution = GroupSessionBuilder(alice.store).create(alice.address, distributionId)
        check(alice.store.loadSenderKey(alice.address, distributionId) != null) {
            "creating a distribution stored nothing"
        }

        GroupSessionBuilder(bob.store).process(alice.address, SenderKeyDistributionMessage(distribution.serialize()))
        check(bob.store.loadSenderKey(alice.address, distributionId) != null) {
            "processing the distribution stored nothing"
        }
        check(bob.store.loadSenderKey(alice.address, UUID.randomUUID()) == null) {
            "an unknown distribution id loaded a record"
        }

        val sender = GroupCipher(alice.store, alice.address)
        repeat(3) { i ->
            val plaintext = "group message $i".toByteArray()
            val ciphertext = sender.encrypt(distributionId, plaintext)
            check(ciphertext.type == CiphertextMessage.SENDERKEY_TYPE) {
                "group message $i has type ${ciphertext.type}"
            }
            // A fresh store instance per message: the advanced chain state must have been persisted, not cached.
            val decrypted = GroupCipher(reopen(bob.store), alice.address).decrypt(ciphertext.serialize())
            check(decrypted.contentEquals(plaintext)) { "group message $i decrypted to '${String(decrypted)}'" }
        }
    }

    /** One participant: its address and its store. */
    protected data class Party(
        val address: SignalProtocolAddress,
        val identity: IdentityKeyPair,
        val registrationId: Int,
        val store: SignalProtocolStore,
    )

    private fun party(name: String): Party {
        val identity = IdentityKeyPair.generate()
        val registrationId = KeyHelper.generateRegistrationId(false)
        val address = SignalProtocolAddress(name, DEVICE_ID)
        return Party(address, identity, registrationId, newStore(identity, registrationId))
    }

    private fun parties(): Pair<Party, Party> = party("alice") to party("bob")

    /** Stores a one-time, a signed and a Kyber pre-key in this party's store; returns the bundle advertising them. */
    private fun Party.publishBundle(
        preKeyId: Int,
        signedPreKeyId: Int,
        kyberPreKeyId: Int,
    ): PreKeyBundle {
        val now = System.currentTimeMillis()
        val preKey = PreKeyRecord(preKeyId, ECKeyPair.generate())
        val signedPair = ECKeyPair.generate()
        val signedSignature = identity.privateKey.calculateSignature(signedPair.publicKey.serialize())
        val kyberPair = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val kyberSignature = identity.privateKey.calculateSignature(kyberPair.publicKey.serialize())
        store.storePreKey(preKeyId, preKey)
        store.storeSignedPreKey(signedPreKeyId, SignedPreKeyRecord(signedPreKeyId, now, signedPair, signedSignature))
        store.storeKyberPreKey(kyberPreKeyId, KyberPreKeyRecord(kyberPreKeyId, now, kyberPair, kyberSignature))
        return PreKeyBundle(
            registrationId,
            address.deviceId,
            preKeyId,
            preKey.keyPair.publicKey,
            signedPreKeyId,
            signedPair.publicKey,
            signedSignature,
            identity.publicKey,
            kyberPreKeyId,
            kyberPair.publicKey,
            kyberSignature,
        )
    }

    /** [from] encrypts [count] messages to [to], which decrypts each one and must get the plaintext back. */
    private fun roundTrip(
        from: Party,
        to: Party,
        count: Int,
    ) {
        val sender = SessionCipher(from.store, to.address)
        val receiver = SessionCipher(to.store, from.address)
        repeat(count) { i ->
            val plaintext = "${from.address.name} to ${to.address.name} #$i".toByteArray()
            val ciphertext = sender.encrypt(plaintext)
            val decrypted =
                when (ciphertext.type) {
                    CiphertextMessage.PREKEY_TYPE -> receiver.decrypt(PreKeySignalMessage(ciphertext.serialize()))
                    CiphertextMessage.WHISPER_TYPE -> receiver.decrypt(SignalMessage(ciphertext.serialize()))
                    else -> error("unexpected ciphertext type ${ciphertext.type} for message $i")
                }
            check(decrypted.contentEquals(plaintext)) {
                "message $i from ${from.address} decrypted to '${String(decrypted)}'"
            }
        }
    }

    private companion object {
        const val DEVICE_ID = 1
        const val REGISTRATION_ID = 4242
    }
}
