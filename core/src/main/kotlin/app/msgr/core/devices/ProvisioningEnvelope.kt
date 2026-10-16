package app.msgr.core.devices

import app.msgr.core.profile.ProfileKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.kdf.HKDF
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What the phone hands a new device inside the provisioning envelope (MSGR-7.2-ANDROID): the account's [aci], the
 * serialized libsignal IdentityKeyPair ([identityKeyPair], IdentityKeyPair.serialize()), the one-time [linkCode] the
 * relay minted, and the account's [profileKey] when it has one. Never the phone number.
 *
 * This is the one deliberate exception to "identity keys never leave Keystore-backed storage": the key pair exists here
 * in memory only, for the length of one link, sealed to the new device before anything is sent. toString prints
 * nothing of it, and nothing in this package logs.
 *
 * [close] zeroes this object's copy (MSGR-11.31); [DeviceLinker] closes it once the plaintext is built, and
 * [ProvisioningEnvelope.plaintext] zeroes the copy it reads. What no ByteArray fill can reach stays until collected:
 * the base64 String inside the plaintext's JSON text, and libsignal's own IdentityKeyPair object the caller read.
 */
class ProvisioningSecrets(
    val aci: String,
    identityKeyPair: ByteArray,
    val linkCode: String,
    val profileKey: ProfileKey? = null,
) : AutoCloseable {
    private val keyPair = identityKeyPair.copyOf()

    /** A copy of the serialized identity key pair; the reader zeroes it. */
    val identityKeyPair: ByteArray get() = keyPair.copyOf()

    /** Zeroes the held key pair; idempotent. */
    override fun close() {
        keyPair.fill(0)
    }

    /** True once every byte of the held key pair is zero — what the MSGR-11.31 tests check, without exposing it. */
    internal fun isZeroed(): Boolean = keyPair.all { it == ZERO }

    override fun toString(): String = "ProvisioningSecrets(profileKey=${profileKey != null})"

    private companion object {
        const val ZERO: Byte = 0
    }
}

/**
 * The PUT /provisioning/{address} body (msgr-server src/provisioning/routes.ts; field names and order are the
 * contract's): standard padded base64 of the phone's 33-byte ephemeral public key, of the 12-byte nonce, and of the
 * AES-GCM ciphertext followed by its 16-byte tag. Opaque to the relay; toString prints none of it.
 */
@Serializable
data class ProvisioningBody(
    val ephemeralPublicKey: String,
    val nonce: String,
    val ciphertext: String,
) {
    /** The exact JSON text PUT /provisioning/{address} carries. */
    fun json(): String = DevicesJson.encodeToString(serializer(), this)

    override fun toString(): String = "ProvisioningBody(${ciphertext.length})"
}

/**
 * The provisioning envelope (MSGR-7.2-ANDROID; identical in MSGR-7.3-IOS and the new-device side MSGR-10.1-XREPO;
 * construction and test vector in docs/provisioning.md):
 *
 * - agreement = X25519(phone ephemeral private, new device public) — libsignal ECPrivateKey.calculateAgreement.
 * - key = libsignal HKDF-SHA256(agreement, salt empty, info UTF-8 "msgr-provisioning", 32 bytes).
 * - ciphertext = javax.crypto AES-256-GCM(key, 12-byte random nonce, no AAD) of the plaintext, tag appended.
 * - plaintext = UTF-8 JSON `{"v":1,"aci","identityKeyPair","linkCode","profileKey"?}` in that order, no whitespace;
 *   `profileKey` (standard base64 of 32 bytes) is omitted when the phone has none.
 *
 * (The ticket names libsignal's old `Curve` helpers; libsignal 0.86 folded them into [ECKeyPair.generate] and
 * [ECPrivateKey.calculateAgreement] — the same X25519.) All cryptography is library code; only the layout is msgr's.
 * The ephemeral key pair and nonce are parameters so the contract vector is reproducible; production passes fresh ones.
 */
object ProvisioningEnvelope {
    /** The plaintext's only version. */
    const val VERSION = 1

    /** HKDF info, UTF-8. */
    const val INFO = "msgr-provisioning"

    /** AES-256: the derived key length. */
    const val KEY_BYTES = 32

    /** GCM nonce length. */
    const val NONCE_BYTES = 12

    /** GCM tag length, appended to the ciphertext. */
    const val TAG_BYTES = 16

    /** msgr-server's MAX_PROVISIONING_BODY_BYTES: the largest PUT /provisioning/{address} body (16 KiB). */
    const val MAX_BODY_BYTES = 16 * 1024

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = TAG_BYTES * 8
    private val random = SecureRandom()

    /** The contract's plaintext for [secrets], as UTF-8 bytes; the key-pair copy it reads is zeroed (MSGR-11.31). */
    fun plaintext(secrets: ProvisioningSecrets): ByteArray {
        val keyPair = secrets.identityKeyPair
        return try {
            buildJsonObject {
                put("v", VERSION)
                put("aci", secrets.aci)
                put("identityKeyPair", b64(keyPair))
                put("linkCode", secrets.linkCode)
                secrets.profileKey?.let { put("profileKey", it.toBase64()) }
            }.toString().toByteArray(Charsets.UTF_8)
        } finally {
            keyPair.fill(0)
        }
    }

    /**
     * Seals [plaintext] to the new device's 33-byte [newDevicePublicKey] with [ephemeral] and [nonce] (fresh random
     * ones unless a test pins them). Throws IllegalArgumentException for a key libsignal refuses or a wrong-size nonce.
     */
    fun seal(
        newDevicePublicKey: ByteArray,
        plaintext: ByteArray,
        ephemeral: ECKeyPair = ECKeyPair.generate(),
        nonce: ByteArray = newNonce(),
    ): ProvisioningBody {
        require(nonce.size == NONCE_BYTES) { "nonce must be $NONCE_BYTES bytes" }
        val peer =
            try {
                ECPublicKey(newDevicePublicKey)
            } catch (e: InvalidKeyException) {
                throw IllegalArgumentException("not a libsignal public key", e)
            }
        val key = deriveKey(agreement(ephemeral.privateKey, peer))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val sealed = cipher.doFinal(plaintext)
        key.fill(0)
        return ProvisioningBody(b64(ephemeral.publicKey.serialize()), b64(nonce), b64(sealed))
    }

    /**
     * The new device's half (MSGR-10.1-XREPO opens exactly this): [body] opened with [newDevicePrivateKey]; null when
     * any field is malformed or the tag does not verify.
     */
    fun open(
        newDevicePrivateKey: ECPrivateKey,
        body: ProvisioningBody,
    ): ByteArray? = try {
        val ephemeral = ECPublicKey(unb64(body.ephemeralPublicKey))
        val nonce = unb64(body.nonce)
        val key = deriveKey(agreement(newDevicePrivateKey, ephemeral))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.doFinal(unb64(body.ciphertext)).also { key.fill(0) }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: InvalidKeyException) {
        null
    } catch (_: IllegalArgumentException) {
        // Not base64, or a nonce GCMParameterSpec refuses.
        null
    }

    /** X25519 of [ours] and [theirs]: libsignal's agreement, 32 bytes. */
    internal fun agreement(
        ours: ECPrivateKey,
        theirs: ECPublicKey,
    ): ByteArray = ours.calculateAgreement(theirs)

    /** The AES key: libsignal HKDF-SHA256 over [agreement], empty salt, info [INFO]. */
    internal fun deriveKey(agreement: ByteArray): ByteArray {
        val info = INFO.toByteArray(Charsets.UTF_8)
        return HKDF.deriveSecrets(agreement, ByteArray(0), info, KEY_BYTES)
    }

    private fun newNonce(): ByteArray = ByteArray(NONCE_BYTES).also(random::nextBytes)

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
