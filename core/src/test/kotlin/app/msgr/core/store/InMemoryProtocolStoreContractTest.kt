package app.msgr.core.store

import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.state.SignalProtocolStore

/** The protocol-store contract against the in-memory TOFU store, on the JVM (MSGR-3.3-ANDROID AC3, unit half). */
class InMemoryProtocolStoreContractTest : ProtocolStoreContractTest() {
    override fun newStore(
        identity: IdentityKeyPair,
        registrationId: Int,
    ): SignalProtocolStore = TofuInMemorySignalProtocolStore(identity, registrationId)
}
