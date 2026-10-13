package app.msgr.core.store

import app.msgr.core.keys.MsgrPreKeyStore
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
import org.signal.libsignal.protocol.state.IdentityKeyStore.Direction
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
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
 * plain `check`s carrying the actual values so no JUnit 5 class is needed at runtime on a device. A JUnit 4 subclass
 * must re-annotate every NEW contract method too, or the device silently skips it.
 *
 * Since MSGR-3.4-ANDROID the contract is over [MsgrPreKeyStore]: key_meta, and one-time vs last-resort Kyber keys.
 * Since MSGR-2.6-ANDROID every store is also an [IdentityVerificationStore]: verified follows the key, per account.
 */
abstract class ProtocolStoreContractTest {
    /** A fresh, empty store for one party, seeded with [identity] and [registrationId]. */
    protected abstract fun newStore(
        identity: IdentityKeyPair,
        registrationId: Int,
    ): MsgrPreKeyStore

    /**
     * A NEW store instance over the same persisted state as [store] — what a process restart yields. Stores with
     * no persistence return [store] itself.
     */
    protected open fun reopen(store: MsgrPreKeyStore): MsgrPreKeyStore = store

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

    @Test
    open fun keyMetaRoundTripsOverwritesRemovesAndSurvivesAFreshStoreInstance() {
        val store = newStore(IdentityKeyPair.generate(), REGISTRATION_ID)
        check(store.readMeta("next_prekey_id") == null) { "unwritten meta read ${store.readMeta("next_prekey_id")}" }

        store.writeMeta("next_prekey_id", "7")
        store.writeMeta("next_prekey_id", "8")
        store.writeMeta("last_refresh_at", "1700000000000")
        store.removeMeta("last_refresh_at")
        store.removeMeta("never_written")

        val reopened = reopen(store)
        check(reopened.readMeta("next_prekey_id") == "8") {
            "next_prekey_id reads ${reopened.readMeta("next_prekey_id")}, expected the overwrite 8"
        }
        check(reopened.readMeta("last_refresh_at") == null) {
            "removed last_refresh_at still reads ${reopened.readMeta("last_refresh_at")}"
        }
    }

    @Test
    open fun aOneTimeKyberPreKeyIsDeletedOnUseButTheLastResortOneIsKept() {
        val (alice, bob) = parties()
        val lastResort = bob.kyberRecord(LAST_RESORT_KYBER_ID)
        bob.store.storeLastResortKyberPreKey(LAST_RESORT_KYBER_ID, lastResort)
        val bundle = bob.publishBundle(preKeyId = 7, signedPreKeyId = 1, kyberPreKeyId = 7)

        SessionBuilder(alice.store, bob.address).process(bundle)
        roundTrip(alice, bob, count = 1)

        check(!bob.store.containsPreKey(7)) { "one-time pre-key 7 is still present after its pre-key message" }
        check(!bob.store.containsKyberPreKey(7)) { "one-time Kyber pre-key 7 is still present after use" }
        val consumed = runCatching { bob.store.loadKyberPreKey(7) }.exceptionOrNull()
        check(consumed is InvalidKeyIdException) { "loadKyberPreKey(7) after consumption threw $consumed" }

        // A second sender gets the last-resort key (the one-time pool is empty) and uses it: it must survive.
        val carol = party("carol")
        val signed = bob.store.loadSignedPreKey(1)
        val lastResortBundle =
            PreKeyBundle(
                bob.registrationId,
                bob.address.deviceId,
                NO_PRE_KEY,
                null,
                1,
                signed.keyPair.publicKey,
                signed.signature,
                bob.identity.publicKey,
                LAST_RESORT_KYBER_ID,
                lastResort.keyPair.publicKey,
                lastResort.signature,
            )
        SessionBuilder(carol.store, bob.address).process(lastResortBundle)
        roundTrip(carol, bob, count = 1)

        val reopened = reopen(bob.store)
        check(reopened.containsKyberPreKey(LAST_RESORT_KYBER_ID)) { "last-resort Kyber key was deleted on use" }
        val kept = reopened.loadKyberPreKey(LAST_RESORT_KYBER_ID)
        check(kept.serialize().contentEquals(lastResort.serialize())) { "last-resort record changed (id ${kept.id})" }
    }

    @Test
    open fun removeKyberPreKeyDeletesAOneTimeOrALastResortKeyAndLeavesTheOthers() {
        val (_, bob) = parties()
        bob.store.storeKyberPreKey(7, bob.kyberRecord(7))
        bob.store.storeKyberPreKey(8, bob.kyberRecord(8))
        bob.store.storeLastResortKyberPreKey(LAST_RESORT_KYBER_ID, bob.kyberRecord(LAST_RESORT_KYBER_ID))

        bob.store.removeKyberPreKey(7)
        bob.store.removeKyberPreKey(LAST_RESORT_KYBER_ID)
        bob.store.removeKyberPreKey(NEVER_STORED_KYBER_ID)

        val reopened = reopen(bob.store)
        check(!reopened.containsKyberPreKey(7)) { "one-time Kyber pre-key 7 survived removeKyberPreKey" }
        check(!reopened.containsKyberPreKey(LAST_RESORT_KYBER_ID)) { "last-resort Kyber key survived removeKyberPreKey" }
        val left = reopened.loadKyberPreKeys().map { it.id }
        check(left == listOf(8)) { "Kyber pre-keys left after removing 7 and the last resort: $left" }
    }

    @Test
    open fun verifiedDefaultsFalseAndIsSetOnlyForTheKeyOnRecord() {
        val store = newStore(IdentityKeyPair.generate(), REGISTRATION_ID)
        val verification = store.verification()
        val key = IdentityKeyPair.generate().publicKey
        val stale = IdentityKeyPair.generate().publicKey.serialize()
        check(!verification.setVerified(PEER, key.serialize(), true)) { "verified a peer with no identity on record" }
        store.saveIdentity(SignalProtocolAddress(PEER, 1), key)
        store.saveIdentity(SignalProtocolAddress(PEER, 2), key)

        check(!verification.isVerified(PEER)) { "a new identity reads verified" }
        check(!verification.setVerified(PEER, stale, true)) { "a key that is not on record was marked verified" }
        check(!verification.isVerified(PEER)) { "a refused setVerified still verified the peer" }
        check(verification.setVerified(PEER, key.serialize(), true)) { "the key on record could not be verified" }
        check(verification.setVerified(PEER, stale, false)) { "un-verifying was refused" }
        check(!verification.isVerified(PEER)) { "the peer still reads verified after un-verifying" }
        check(verification.setVerified(PEER, key.serialize(), true)) { "the key could not be verified again" }
        check(reopen(store).verification().isVerified(PEER)) { "verified did not survive a fresh store instance" }
    }

    @Test
    open fun aChangedKeyClearsVerifiedAndTheSameKeyKeepsIt() {
        val store = newStore(IdentityKeyPair.generate(), REGISTRATION_ID)
        val verification = store.verification()
        val peer = SignalProtocolAddress(PEER, 1)
        val key = IdentityKeyPair.generate().publicKey
        store.saveIdentity(peer, key)
        check(verification.setVerified(PEER, key.serialize(), true)) { "the key on record could not be verified" }

        store.saveIdentity(peer, key)
        check(store.isTrustedIdentity(peer, key, Direction.RECEIVING)) { "the verified key was refused for RECEIVING" }
        check(verification.isVerified(PEER)) { "re-saving the SAME key cleared verified" }

        val changed = IdentityKeyPair.generate().publicKey
        check(store.isTrustedIdentity(peer, changed, Direction.RECEIVING)) { "a changed key was refused for RECEIVING" }
        check(!verification.isVerified(PEER)) { "isTrustedIdentity(RECEIVING) with a changed key kept verified" }
        check(verification.isFlagged(PEER)) { "a changed key is not flagged" }

        check(verification.setVerified(PEER, changed.serialize(), true)) { "the new key could not be verified" }
        check(!verification.isFlagged(PEER)) { "verifying the key on record did not also accept it" }
        store.saveIdentity(peer, IdentityKeyPair.generate().publicKey)
        check(!verification.isVerified(PEER)) { "saveIdentity with a changed key kept verified" }
    }

    @Test
    open fun acceptIdentityTrustsEveryFlaggedDeviceRowOnlyForTheMatchingKey() {
        val store = newStore(IdentityKeyPair.generate(), REGISTRATION_ID)
        val verification = store.verification()
        val old = IdentityKeyPair.generate().publicKey
        val new = IdentityKeyPair.generate().publicKey
        listOf(1, 2).forEach { device ->
            val address = SignalProtocolAddress(PEER, device)
            store.saveIdentity(address, old)
            store.isTrustedIdentity(address, new, Direction.RECEIVING)
        }
        check(verification.isFlagged(PEER)) { "two changed device rows are not flagged" }

        check(!verification.acceptIdentity(PEER, old.serialize())) { "accepting a key that is not on record succeeded" }
        check(verification.isFlagged(PEER)) { "a refused accept cleared the flag" }
        check(verification.acceptIdentity(PEER, new.serialize())) { "accepting the new key was refused" }

        listOf(1, 2).forEach { device ->
            val address = SignalProtocolAddress(PEER, device)
            check(store.isTrustedIdentity(address, new, Direction.SENDING)) { "device $device refused after accept" }
        }
        check(!verification.isVerified(PEER)) { "accepting a new key verified it" }
        check(!reopen(store).verification().isFlagged(PEER)) { "the accept did not survive a fresh store instance" }
    }

    /** [this] as an [IdentityVerificationStore]: every msgr protocol store is one since MSGR-2.6-ANDROID. */
    private fun MsgrPreKeyStore.verification(): IdentityVerificationStore = checkNotNull(this as? IdentityVerificationStore) { "$this is not an IdentityVerificationStore" }

    /** One participant: its address and its store. */
    protected data class Party(
        val address: SignalProtocolAddress,
        val identity: IdentityKeyPair,
        val registrationId: Int,
        val store: MsgrPreKeyStore,
    )

    private fun party(name: String): Party {
        val identity = IdentityKeyPair.generate()
        val registrationId = KeyHelper.generateRegistrationId(false)
        val address = SignalProtocolAddress(name, DEVICE_ID)
        return Party(address, identity, registrationId, newStore(identity, registrationId))
    }

    private fun parties(): Pair<Party, Party> = party("alice") to party("bob")

    /** A signed Kyber-1024 record for this party, not stored. */
    private fun Party.kyberRecord(id: Int): KyberPreKeyRecord {
        val pair = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val signature = identity.privateKey.calculateSignature(pair.publicKey.serialize())
        return KyberPreKeyRecord(id, System.currentTimeMillis(), pair, signature)
    }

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
        const val LAST_RESORT_KYBER_ID = 99
        const val NEVER_STORED_KYBER_ID = 4242
        const val PEER = "peer"

        /** PreKeyBundle's "no one-time pre-key" id, as libsignal's own bundles use. */
        const val NO_PRE_KEY = -1
    }
}
