package app.msgr.android

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.db.MsgrDb
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.rules.ExternalResource
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.SessionRecord

/** The app under test's context. */
fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

/**
 * Starts each test with NO msgr.db, no wrapped key and no Keystore wrapping key — a true first open — and leaves none
 * behind. Runs on the single-writer dispatcher, so it never closes the database under an in-flight store call.
 */
class FreshMsgrDbRule : ExternalResource() {
    override fun before() = reset()

    override fun after() = reset()

    private fun reset() = runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.deleteForTest(targetContext()) } }
}

/** Closes msgr.db (on the single-writer dispatcher) so the next MsgrDb.get opens it afresh, as a new process would. */
fun closeMsgrDb() = runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.closeForTest() } }

/**
 * A REAL session record (not an empty one) for a remote "bob.1": alice processes bob's pre-key bundle in in-memory
 * stores. Its serialized bytes are hundreds of high-entropy bytes, so "absent from the file" cannot pass by luck.
 */
fun establishedSession(): Pair<SignalProtocolAddress, SessionRecord> {
    val bobAddress = SignalProtocolAddress("bob", 1)
    val bobIdentity = IdentityKeyPair.generate()
    val alice = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), 1111)
    val preKey = ECKeyPair.generate()
    val signedPreKey = ECKeyPair.generate()
    val kyber = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
    val bundle =
        PreKeyBundle(
            2222,
            bobAddress.deviceId,
            1,
            preKey.publicKey,
            1,
            signedPreKey.publicKey,
            bobIdentity.privateKey.calculateSignature(signedPreKey.publicKey.serialize()),
            bobIdentity.publicKey,
            1,
            kyber.publicKey,
            bobIdentity.privateKey.calculateSignature(kyber.publicKey.serialize()),
        )
    SessionBuilder(alice, bobAddress).process(bundle)
    return bobAddress to checkNotNull(alice.loadSession(bobAddress)) { "no session after processing the bundle" }
}

/** True when [needle] occurs as a contiguous run anywhere in this array. */
fun ByteArray.containsSequence(needle: ByteArray): Boolean {
    if (needle.isEmpty() || needle.size > size) return needle.isEmpty()
    return (0..size - needle.size).any { start -> needle.indices.all { this[start + it] == needle[it] } }
}
