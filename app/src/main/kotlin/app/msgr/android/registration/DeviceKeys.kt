package app.msgr.android.registration

import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.util.KeyHelper
import java.security.SecureRandom
import java.util.Base64

/**
 * The secrets a new device is born with. Generated only once the code is verified, kept in memory until the
 * server accepts them, then persisted by DeviceCredentialStore — never logged, never saved in instance state.
 */
class NewDeviceKeys(
    /** libsignal's serialized IdentityKeyPair (private key included) — stored, never sent. */
    val identityKeyPair: ByteArray,
    /** The serialized public identity key sent to POST /registration. */
    val publicIdentityKey: ByteArray,
    val registrationId: Int,
    /** 32 SecureRandom bytes, base64url without padding; the server keeps only its Argon2id hash. */
    val password: String,
) {
    /** Never prints key material or the password. */
    override fun toString(): String = "NewDeviceKeys(registrationId=$registrationId)"
}

/** Mints [NewDeviceKeys]; an interface so UI tests can run the flow without depending on key randomness. */
fun interface DeviceKeyFactory {
    /** Generates a fresh identity key pair, registration id and device password. */
    fun create(): NewDeviceKeys
}

/**
 * The production [DeviceKeyFactory]: libsignal for the protocol keys (never hand-rolled), SecureRandom for the
 * password.
 */
object LibsignalDeviceKeyFactory : DeviceKeyFactory {
    private const val PASSWORD_BYTES = 32
    private val random = SecureRandom()

    override fun create(): NewDeviceKeys {
        val identity = IdentityKeyPair.generate()
        val passwordBytes = ByteArray(PASSWORD_BYTES).also(random::nextBytes)
        return NewDeviceKeys(
            identityKeyPair = identity.serialize(),
            publicIdentityKey = identity.publicKey.serialize(),
            // false = the 14-bit id range the server accepts (1..16383).
            registrationId = KeyHelper.generateRegistrationId(false),
            password = Base64.getUrlEncoder().withoutPadding().encodeToString(passwordBytes),
        )
    }
}
