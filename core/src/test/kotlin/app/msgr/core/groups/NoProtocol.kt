package app.msgr.core.groups

import app.msgr.core.store.TofuInMemorySignalProtocolStore
import org.signal.libsignal.protocol.IdentityKeyPair

/** A protocol store for tests whose group path never reaches libsignal (refused, or HTTP-only). */
object NoProtocol {
    val store = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), 1)
}
