package app.msgr.core.store

import app.msgr.core.keys.MsgrPreKeyStore
import org.signal.libsignal.protocol.IdentityKeyPair

/**
 * The protocol-store contract against the in-memory TOFU store, on the JVM (MSGR-3.3-ANDROID AC3 and the
 * MSGR-3.4-ANDROID pre-key seam, unit half).
 */
class InMemoryProtocolStoreContractTest : ProtocolStoreContractTest() {
    override fun newStore(
        identity: IdentityKeyPair,
        registrationId: Int,
    ): MsgrPreKeyStore = TofuInMemorySignalProtocolStore(identity, registrationId)
}
