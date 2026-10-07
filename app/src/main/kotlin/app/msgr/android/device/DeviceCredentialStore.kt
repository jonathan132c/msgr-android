// androidx.security:security-crypto 1.1.0 deprecates EncryptedSharedPreferences/MasterKey upstream (Google now
// points to the platform Keystore APIs directly). MSGR-3.2-ANDROID names exactly this storage —
// EncryptedSharedPreferences on an AES256_GCM MasterKey — so it is used deliberately and the deprecation is
// suppressed for THIS file only, keeping allWarningsAsErrors on everywhere else. Migrating off it is a localized
// change here, the store's only home.
@file:Suppress("DEPRECATION")

package app.msgr.android.device

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.StrongBoxUnavailableException
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import app.msgr.core.registration.DeviceCredentials
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.Base64

/**
 * The ONLY reader and writer of the device credential: {aci, deviceId, password, identityKeyPair, registrationId}
 * in EncryptedSharedPreferences "msgr.device", whose keys and values are encrypted under an Android-Keystore
 * MasterKey (AES256_GCM). Nothing else in the app opens that file, so the credential never touches disk in
 * plaintext and moving the identity key pair to the protocol store (MSGR-3.3-ANDROID) is a change to this class only.
 */
class DeviceCredentialStore private constructor(
    private val prefs: SharedPreferences,
) {
    /** True once a registration has completed on this install; decides chat shell vs phone screen at launch. */
    fun exists(): Boolean = prefs.contains(KEY_ACI) && prefs.contains(KEY_PASSWORD)

    /** The stored credential, or null before registration. */
    fun load(): DeviceCredentials? {
        val aci = prefs.getString(KEY_ACI, null)
        val password = prefs.getString(KEY_PASSWORD, null)
        val deviceId = prefs.getInt(KEY_DEVICE_ID, NO_DEVICE_ID).takeIf { it != NO_DEVICE_ID }
        return if (aci == null || password == null || deviceId == null) {
            null
        } else {
            DeviceCredentials(aci = aci, deviceId = deviceId, password = password)
        }
    }

    /**
     * The serialized libsignal IdentityKeyPair (private key included). Held here only until MSGR-3.3-ANDROID moves
     * it into the protocol store; named plainly so that migration can find it.
     */
    fun identityKeyPair(): ByteArray? = prefs.getString(KEY_IDENTITY_KEY_PAIR, null)?.let {
        Base64.getDecoder().decode(it)
    }

    /** This install's libsignal registration id, or null before registration. */
    fun registrationId(): Int? = prefs.getInt(KEY_REGISTRATION_ID, NO_REGISTRATION_ID).takeIf {
        it != NO_REGISTRATION_ID
    }

    /** Persists a completed registration atomically (commit, not apply: the caller navigates on success). */
    // lint UseKtx: core-ktx's SharedPreferences.edit discards commit()'s Boolean, and that Boolean is this
    // function's contract (the flow navigates only on a confirmed write).
    @SuppressLint("UseKtx")
    fun save(
        credentials: DeviceCredentials,
        identityKeyPair: ByteArray,
        registrationId: Int,
    ): Boolean = prefs
        .edit()
        .putString(KEY_ACI, credentials.aci)
        .putInt(KEY_DEVICE_ID, credentials.deviceId)
        .putString(KEY_PASSWORD, credentials.password)
        .putString(KEY_IDENTITY_KEY_PAIR, Base64.getEncoder().encodeToString(identityKeyPair))
        .putInt(KEY_REGISTRATION_ID, registrationId)
        .commit()

    /** Removes the credential (tests, and a future "unregister"). */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun clear(): Boolean = prefs.edit().clear().commit()

    /** The single process-wide instance; building it touches the Keystore, so it is created once. */
    companion object {
        /** File name of the encrypted preferences (lands as shared_prefs/msgr.device.xml, ciphertext only). */
        const val PREFS_NAME = "msgr.device"
        private const val KEY_ACI = "device.aci"
        private const val KEY_DEVICE_ID = "device.deviceId"
        private const val KEY_PASSWORD = "device.password"
        private const val KEY_IDENTITY_KEY_PAIR = "device.identityKeyPair"
        private const val KEY_REGISTRATION_ID = "device.registrationId"
        private const val NO_DEVICE_ID = 0
        private const val NO_REGISTRATION_ID = 0

        @Volatile
        private var instance: DeviceCredentialStore? = null

        /** Returns the store, creating the Keystore master key and the encrypted file on first use. */
        fun get(context: Context): DeviceCredentialStore = instance ?: synchronized(this) {
            instance ?: DeviceCredentialStore(open(context.applicationContext)).also { instance = it }
        }

        private fun open(context: Context): SharedPreferences = EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey(context),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

        /**
         * AES256_GCM master key in the Android Keystore, StrongBox-backed where the device has a StrongBox. The
         * software fallback is deliberate and documented by the spec: devices (and every emulator) without a
         * StrongBox secure element throw StrongBoxUnavailableException at key generation, and the credential must
         * still be stored — so we fall back to the regular (TEE or software) Keystore, which still keeps the key
         * material out of the app's process and off disk in plaintext.
         */
        // detekt InstanceOfCheckForException: minSdk 26 predates StrongBoxUnavailableException (API 28), so a
        // dedicated catch clause would name a class that does not exist on those devices; the guarded `is` is the
        // only safe shape.
        @Suppress("InstanceOfCheckForException")
        private fun masterKey(context: Context): MasterKey = try {
            buildMasterKey(context, strongBox = true)
        } catch (e: ProviderException) {
            // StrongBoxUnavailableException (API 28+) is a ProviderException; anything else is a real failure.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && e is StrongBoxUnavailableException) {
                buildMasterKey(context, strongBox = false)
            } else {
                throw e
            }
        } catch (e: GeneralSecurityException) {
            if (e.cause is ProviderException) buildMasterKey(context, strongBox = false) else throw e
        }

        private fun buildMasterKey(
            context: Context,
            strongBox: Boolean,
        ): MasterKey = MasterKey
            .Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .setRequestStrongBoxBacked(strongBox)
            .build()
    }
}
