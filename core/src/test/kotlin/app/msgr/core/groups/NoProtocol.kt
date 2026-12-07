package app.msgr.core.groups

import app.msgr.core.messaging.OwnDeviceSessions
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import org.signal.libsignal.protocol.IdentityKeyPair

/** A protocol store for tests whose group path never reaches libsignal (refused, or HTTP-only). */
object NoProtocol {
    val store = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), 1)

    /** MSGR-6.17-ANDROID: own-device sessions such a test never asks for; it fails loudly if one does. */
    val ownSessions = OwnDeviceSessions { _, _ -> error("this test's group path builds no own-device session") }
}
