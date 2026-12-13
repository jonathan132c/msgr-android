package app.msgr.core.messaging

import org.signal.libsignal.protocol.DuplicateMessageException
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.InvalidMessageException
import org.signal.libsignal.protocol.InvalidVersionException
import org.signal.libsignal.protocol.LegacyMessageException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.UntrustedIdentityException
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.SignalProtocolStore
import java.util.Base64

// MessageReceiver's decrypt step, split out of MessageReceiver.kt for the file-size cap (same package, same rules;
// ReceiveParsing.kt's pattern).

/** Decrypts [envelope] from [address] over [protocol]; [selfAci] is this account, for the forged-sibling check. */
internal fun decryptEnvelope(
    protocol: SignalProtocolStore,
    selfAci: String,
    address: SignalProtocolAddress,
    envelope: IncomingEnvelope,
): Decrypted = try {
    val bytes = Base64.getDecoder().decode(envelope.content)
    val cipher = SessionCipher(protocol, address)
    val preKey = preKeyMessage(envelope.type, bytes)
    when {
        preKey == null -> Decrypted.Bytes(cipher.decrypt(SignalMessage(bytes)))
        forgedSibling(protocol, selfAci, address, preKey) -> Decrypted.Failed(DecryptFailure.UntrustedIdentity)
        else -> Decrypted.Bytes(cipher.decrypt(preKey))
    }
} catch (_: IllegalArgumentException) {
    Decrypted.Failed(DecryptFailure.Malformed)
} catch (_: DuplicateMessageException) {
    Decrypted.Failed(DecryptFailure.Duplicate)
} catch (_: UntrustedIdentityException) {
    Decrypted.Failed(DecryptFailure.UntrustedIdentity)
} catch (_: NoSessionException) {
    Decrypted.Failed(DecryptFailure.NoSession)
} catch (_: InvalidMessageException) {
    Decrypted.Failed(DecryptFailure.Invalid)
} catch (_: InvalidKeyIdException) {
    Decrypted.Failed(DecryptFailure.Invalid)
} catch (_: InvalidKeyException) {
    Decrypted.Failed(DecryptFailure.Invalid)
} catch (_: InvalidVersionException) {
    Decrypted.Failed(DecryptFailure.Invalid)
} catch (_: LegacyMessageException) {
    Decrypted.Failed(DecryptFailure.Invalid)
}

/**
 * MSGR-7.2-ANDROID: every linked device shares this account's identity key, so an own-aci PreKeySignalMessage
 * (prekey, call or typing envelope) under any other key is a forged sibling — refused before libsignal stores a
 * session or identity.
 */
private fun forgedSibling(
    protocol: SignalProtocolStore,
    selfAci: String,
    address: SignalProtocolAddress,
    preKey: PreKeySignalMessage,
): Boolean = address.name == selfAci && preKey.identityKey != protocol.identityKeyPair.publicKey
