package app.msgr.core.registration

import java.util.Base64

/**
 * The credential a registered device authenticates with: the account's [aci], this phone's [deviceId] and the
 * device [password] the server holds only as an Argon2id hash. A plain value in :core so the registration flow
 * can return it and its header format is unit-tested on the JVM; :app's DeviceCredentialStore is the only thing
 * that persists or reads it (EncryptedSharedPreferences on a Keystore key).
 */
class DeviceCredentials(
    val aci: String,
    val deviceId: Int,
    val password: String,
) {
    /** `Authorization` value for every authenticated request: `Basic base64("<aci>.<deviceId>:<password>")`. */
    fun basicAuthHeader(): String {
        val userPass = "$aci.$deviceId:$password".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.getEncoder().encodeToString(userPass)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is DeviceCredentials) return false
        return other.aci == aci && other.deviceId == deviceId && other.password == password
    }

    override fun hashCode(): Int = (aci.hashCode() * HASH_PRIME + deviceId) * HASH_PRIME + password.hashCode()

    /** Never prints the password or the aci: this value must not leak through a log line or an exception message. */
    override fun toString(): String = "DeviceCredentials(deviceId=$deviceId)"

    private companion object {
        const val HASH_PRIME = 31
    }
}
