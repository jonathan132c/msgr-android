package app.msgr.core.devices

import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.ecc.ECPublicKey
import java.util.Base64

/** What [ProvisioningQr.parse] read: a [ProvisioningTarget], or [Invalid] for anything the contract refuses. */
sealed interface ProvisioningQrResult {
    /** A well-formed link code: where to relay the envelope and whom to seal it to. */
    data class Parsed(
        val target: ProvisioningTarget,
    ) : ProvisioningQrResult

    /** Another scheme or host, a missing or repeated parameter, or a key that is not a 33-byte 0x05 public key. */
    data object Invalid : ProvisioningQrResult
}

/**
 * The new device a scanned QR names (MSGR-7.2-ANDROID): its provisioning [address] on the relay and its 33-byte
 * libsignal [publicKey] (0x05 followed by the X25519 key). Equality compares the key's contents; toString prints
 * neither — the address is a live relay mailbox for the next ten minutes.
 */
class ProvisioningTarget(
    val address: String,
    publicKey: ByteArray,
) {
    private val key = publicKey.copyOf()

    /** A copy of the 33 public-key bytes. */
    val publicKey: ByteArray get() = key.copyOf()

    override fun equals(other: Any?): Boolean = other is ProvisioningTarget &&
        address == other.address &&
        key.contentEquals(other.key)

    override fun hashCode(): Int = address.hashCode() * HASH + key.contentHashCode()

    override fun toString(): String = "ProvisioningTarget"

    private companion object {
        const val HASH = 31
    }
}

/**
 * The device-linking QR (MSGR-7.2-ANDROID; identical in MSGR-7.3-IOS and the new-device side MSGR-10.1-XREPO; the
 * grammar is docs/provisioning.md): exactly `msgr://link?address=<address>&key=<unpadded base64url of the new device's
 * 33-byte libsignal public key>`. Strict, because the text comes from whatever the camera sees: another scheme or host,
 * a missing or repeated parameter, an address that is not one safe URL path segment (it goes into an authenticated
 * request path), padding, or a key that is not 33 bytes starting 0x05 (or that libsignal refuses) is [Invalid].
 * Unknown extra parameters are ignored, so a later grammar can add one. Pure JVM; never throws.
 */
object ProvisioningQr {
    /** The only prefix a link code may start with: scheme `msgr`, host `link`, no path. */
    const val PREFIX = "msgr://link?"

    /** A libsignal public key: the 0x05 type byte and 32 X25519 bytes. */
    const val KEY_BYTES = 33

    /** libsignal's type byte for a Curve25519 (X25519) public key. */
    const val KEY_TYPE: Byte = 0x05

    private const val ADDRESS = "address"
    private const val KEY = "key"
    private val SAFE_SEGMENT = Regex("[A-Za-z0-9_-]{1,128}")
    private val UNPADDED_BASE64URL = Regex("[A-Za-z0-9_-]+")

    /** Reads [text] as a link code; [ProvisioningQrResult.Invalid] for anything the contract refuses. */
    // detekt ReturnCount: guard clauses, each refusing one thing the contract lists.
    @Suppress("ReturnCount")
    fun parse(text: String): ProvisioningQrResult {
        if (!text.startsWith(PREFIX)) return ProvisioningQrResult.Invalid
        val params = text.removePrefix(PREFIX).split('&').map { it.split('=', limit = 2) }
        if (params.any { it.size != 2 }) return ProvisioningQrResult.Invalid
        val named = params.groupBy({ it[0] }, { it[1] })
        val address = named[ADDRESS]?.singleOrNull() ?: return ProvisioningQrResult.Invalid
        val encodedKey = named[KEY]?.singleOrNull() ?: return ProvisioningQrResult.Invalid
        if (!SAFE_SEGMENT.matches(address)) return ProvisioningQrResult.Invalid
        val key = decodeKey(encodedKey) ?: return ProvisioningQrResult.Invalid
        return ProvisioningQrResult.Parsed(ProvisioningTarget(address, key))
    }

    /** [encoded] as a 33-byte 0x05 key libsignal accepts, or null. */
    // detekt ReturnCount: guard clauses, each refusing one malformed key.
    @Suppress("ReturnCount")
    private fun decodeKey(encoded: String): ByteArray? {
        if (!UNPADDED_BASE64URL.matches(encoded)) return null
        val bytes =
            try {
                Base64.getUrlDecoder().decode(encoded)
            } catch (_: IllegalArgumentException) {
                null
            }
        if (bytes == null || bytes.size != KEY_BYTES || bytes[0] != KEY_TYPE) return null
        return try {
            ECPublicKey(bytes)
            bytes
        } catch (_: InvalidKeyException) {
            null
        }
    }
}
