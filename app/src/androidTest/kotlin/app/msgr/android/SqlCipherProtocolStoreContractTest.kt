package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlCipherProtocolStore
import app.msgr.android.keys.dbHopping
import app.msgr.android.keys.dbHoppingStore
import app.msgr.core.keys.MsgrPreKeyStore
import app.msgr.core.store.IdentityVerificationStore
import app.msgr.core.store.ProtocolStoreContractTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import java.security.SecureRandom
import java.util.IdentityHashMap
import java.util.UUID

/**
 * :core's protocol-store contract against SqlCipherProtocolStore on a device (MSGR-3.3-ANDROID AC3, instrumented
 * half), through the production dispatcher bridge passed to libsignal JNI. Each party gets its own throwaway
 * SQLCipher database opened with MsgrDb's exact recipe (pragmas + migrations); [reopen] closes it and opens it
 * again with its key, so "fresh instance" means re-read from disk.
 * Each override re-annotates the inherited contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherProtocolStoreContractTest : ProtocolStoreContractTest() {
    private class Opened(
        val name: String,
        val key: ByteArray,
        var db: SupportSQLiteDatabase,
    )

    private val random = SecureRandom()
    private val databases = mutableListOf<Opened>()
    private val byStore = IdentityHashMap<MsgrPreKeyStore, Opened>()

    override fun newStore(
        identity: IdentityKeyPair,
        registrationId: Int,
    ): MsgrPreKeyStore {
        val name = "contract-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val opened = Opened(name, key, MsgrDb.openEncrypted(targetContext(), name, key))
        SqlCipherProtocolStore.seedIdentity(opened.db, identity.serialize(), registrationId)
        databases += opened
        return bridged(SqlCipherProtocolStore(opened.db)).also { byStore[it] = opened }
    }

    override fun reopen(store: MsgrPreKeyStore): MsgrPreKeyStore {
        val opened = checkNotNull(byStore[store]) { "reopen of a store this test did not create: $store" }
        opened.db.close()
        opened.db = MsgrDb.openEncrypted(targetContext(), opened.name, opened.key)
        return bridged(SqlCipherProtocolStore(opened.db)).also { byStore[it] = opened }
    }

    /**
     * [real] as production hands it out: the libsignal side through [dbHoppingStore] (the JNI-safe bridge) and the
     * MSGR-2.6-ANDROID verification side through [dbHopping], as Messaging wires it — both on [MsgrDb.dispatcher].
     */
    private class Bridged(
        real: SqlCipherProtocolStore,
    ) : MsgrPreKeyStore by dbHoppingStore(real, MsgrDb.dispatcher),
        IdentityVerificationStore by dbHopping(IdentityVerificationStore::class.java, real, MsgrDb.dispatcher)

    private fun bridged(real: SqlCipherProtocolStore): MsgrPreKeyStore = Bridged(real)

    @After
    fun deleteDatabases() {
        databases.forEach {
            it.db.close()
            targetContext().deleteDatabase(it.name)
        }
    }

    @Test
    override fun storeReturnsTheIdentityAndRegistrationIdItWasSeededWith() = super.storeReturnsTheIdentityAndRegistrationIdItWasSeededWith()

    @Test
    override fun twoPartiesEstablishASessionFromAPreKeyBundleAndRoundTripThreeMessagesEachWay() = super.twoPartiesEstablishASessionFromAPreKeyBundleAndRoundTripThreeMessagesEachWay()

    @Test
    override fun aSessionSurvivesAFreshStoreInstance() = super.aSessionSurvivesAFreshStoreInstance()

    @Test
    override fun theFirstPreKeyMessageConsumesTheOneTimePreKeyButNotTheSignedPreKey() = super.theFirstPreKeyMessageConsumesTheOneTimePreKeyButNotTheSignedPreKey()

    @Test
    override fun signedPreKeyRotationKeepsExistingSessionsAndServesNewOnesFromTheNewKey() = super.signedPreKeyRotationKeepsExistingSessionsAndServesNewOnesFromTheNewKey()

    @Test
    override fun senderKeysRoundTripThreeGroupMessages() = super.senderKeysRoundTripThreeGroupMessages()

    @Test
    override fun keyMetaRoundTripsOverwritesRemovesAndSurvivesAFreshStoreInstance() = super.keyMetaRoundTripsOverwritesRemovesAndSurvivesAFreshStoreInstance()

    @Test
    override fun aOneTimeKyberPreKeyIsDeletedOnUseButTheLastResortOneIsKept() = super.aOneTimeKyberPreKeyIsDeletedOnUseButTheLastResortOneIsKept()

    @Test
    override fun removeKyberPreKeyDeletesAOneTimeOrALastResortKeyAndLeavesTheOthers() = super.removeKyberPreKeyDeletesAOneTimeOrALastResortKeyAndLeavesTheOthers()

    @Test
    override fun verifiedDefaultsFalseAndIsSetOnlyForTheKeyOnRecord() = super.verifiedDefaultsFalseAndIsSetOnlyForTheKeyOnRecord()

    @Test
    override fun aChangedKeyClearsVerifiedAndTheSameKeyKeepsIt() = super.aChangedKeyClearsVerifiedAndTheSameKeyKeepsIt()

    @Test
    override fun acceptIdentityTrustsEveryFlaggedDeviceRowOnlyForTheMatchingKey() = super.acceptIdentityTrustsEveryFlaggedDeviceRowOnlyForTheMatchingKey()

    private companion object {
        const val KEY_BYTES = 32
    }
}
