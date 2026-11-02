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
 * plaintext. Since MSGR-3.3-ANDROID it also holds msgr.db's Keystore-WRAPPED database key, and the identity key
 * pair + registration id only until MsgrDb moves them into the protocol store's key_meta on first open. Since
 * MSGR-9.2-ANDROID it holds the secure-backup recovery key while backups are on, and since MSGR-3.17-ANDROID the
 * flag that this registration finished onboarding.
 */
// detekt TooManyFunctions: the ONLY reader/writer of msgr.device by design (every key in one file, one MasterKey);
// MSGR-3.7-ANDROID's invalid flag belongs with the credential it qualifies.
@Suppress("TooManyFunctions")
class DeviceCredentialStore private constructor(
    private val prefs: SharedPreferences,
) {
    /**
     * True once a registration has completed on this install and the server has not refused the credential since
     * ([markInvalid]); decides chat shell vs phone screen at launch.
     */
    fun exists(): Boolean = !isInvalid() && prefs.contains(KEY_ACI) && prefs.contains(KEY_PASSWORD)

    /**
     * The stored credential, or null before registration — and null once the server refused it ([markInvalid]), so
     * Messaging, the pre-key refresh, the outbox, live delivery and push registration all go quiet until the device
     * registers again.
     */
    fun load(): DeviceCredentials? {
        if (isInvalid()) return null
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
     * The serialized libsignal IdentityKeyPair (private key included), held only between registration and msgr.db's
     * next open: MsgrDb then moves it (and [registrationId]) into the protocol store's key_meta and calls
     * [removeIdentityMaterial].
     */
    fun identityKeyPair(): ByteArray? = prefs.getString(KEY_IDENTITY_KEY_PAIR, null)?.let {
        Base64.getDecoder().decode(it)
    }

    /** This install's libsignal registration id, or null before registration. */
    fun registrationId(): Int? = prefs.getInt(KEY_REGISTRATION_ID, NO_REGISTRATION_ID).takeIf {
        it != NO_REGISTRATION_ID
    }

    /**
     * Persists a completed registration atomically (commit, not apply: the caller navigates on success). Clears any
     * [markInvalid] flag: a fresh registration is a credential the server just accepted. Also clears
     * [onboardingComplete] (MSGR-3.17-ANDROID): a new registration onboards again unless msgr.db already holds a
     * username.
     */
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
        .remove(KEY_INVALID)
        .remove(KEY_ONBOARDING_COMPLETE)
        .commit()
        .also { saved -> if (saved) CredentialState.clear() }

    /**
     * Records that the server refused this credential (MSGR-3.7-ANDROID: a 401 on the WebSocket upgrade). From then on
     * [exists] is false and [load] null until [save] stores a new registration; the stored values stay, so nothing
     * else (msgr.db's wrapped key) is lost.
     */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun markInvalid(): Boolean = prefs.edit().putBoolean(KEY_INVALID, true).commit()

    /** True once [markInvalid] ran and no registration has been saved since. */
    fun isInvalid(): Boolean = prefs.getBoolean(KEY_INVALID, false)

    /**
     * Removes the identity key pair and registration id once MSGR-3.3-ANDROID's MsgrDb has copied them into msgr.db's
     * key_meta. Leaves aci/password (and so [exists]) untouched: launch routing does not change.
     */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun removeIdentityMaterial(): Boolean = prefs
        .edit()
        .remove(KEY_IDENTITY_KEY_PAIR)
        .remove(KEY_REGISTRATION_ID)
        .commit()

    /** msgr.db's key as wrapped by the Keystore key "msgr.db" (AES-256-GCM), or null before the first open. */
    fun wrappedDbKey(): WrappedDbKey? {
        val blob = prefs.getString(KEY_DB_KEY_WRAPPED, null)
        val iv = prefs.getString(KEY_DB_KEY_IV, null)
        return if (blob == null || iv == null) {
            null
        } else {
            WrappedDbKey(Base64.getDecoder().decode(blob), Base64.getDecoder().decode(iv))
        }
    }

    /** Persists msgr.db's WRAPPED key (never the raw key); commit() so the database is never keyed before it lands. */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun saveWrappedDbKey(key: WrappedDbKey): Boolean = prefs
        .edit()
        .putString(KEY_DB_KEY_WRAPPED, Base64.getEncoder().encodeToString(key.blob))
        .putString(KEY_DB_KEY_IV, Base64.getEncoder().encodeToString(key.iv))
        .commit()

    /**
     * Removes the credential (tests, and a future "unregister"). msgr.db's wrapped key is kept: without it the
     * database could never be opened again, and wiping the database is a separate, explicit decision.
     */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun clear(): Boolean = prefs
        .edit()
        .remove(KEY_ACI)
        .remove(KEY_DEVICE_ID)
        .remove(KEY_PASSWORD)
        .remove(KEY_IDENTITY_KEY_PAIR)
        .remove(KEY_REGISTRATION_ID)
        .remove(KEY_INVALID)
        .remove(KEY_ONBOARDING_COMPLETE)
        .commit()

    /**
     * True once this registration finished the post-registration onboarding flow (MSGR-3.17-ANDROID), by Skip or by
     * filling in its steps; launch then goes straight to the main screen. Kept with the credential it belongs to, so
     * [save] of a new registration and [clear] both forget it.
     */
    fun onboardingComplete(): Boolean = prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)

    /** Records that onboarding finished; commit() so a process killed right after still launches into main. */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun markOnboardingComplete(): Boolean = prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, true).commit()

    /**
     * The secure-backup recovery key's 40 bytes (MSGR-9.2-ANDROID), or null while backups are off. Kept here — and
     * only here, under the Keystore MasterKey — so the daily backup job can derive its signing key and archiveKey;
     * the copy the user saved is the only recovery path. Never in msgr.db, which the backup itself archives.
     */
    fun recoveryKey(): ByteArray? = prefs.getString(KEY_RECOVERY_KEY, null)?.let { Base64.getDecoder().decode(it) }

    /** Stores the recovery key's [bytes] when backups turn on; commit() so the job never runs without it. */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun saveRecoveryKey(bytes: ByteArray): Boolean = prefs
        .edit()
        .putString(KEY_RECOVERY_KEY, Base64.getEncoder().encodeToString(bytes))
        .commit()

    /** Wipes the stored recovery key (backups turned off). */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun wipeRecoveryKey(): Boolean = prefs.edit().remove(KEY_RECOVERY_KEY).commit()

    /** Removes msgr.db's wrapped key; only for a database that is being deleted with it (MsgrDb). */
    @SuppressLint("UseKtx") // same reason as save(): the commit() result is returned
    fun removeWrappedDbKey(): Boolean = prefs
        .edit()
        .remove(KEY_DB_KEY_WRAPPED)
        .remove(KEY_DB_KEY_IV)
        .commit()

    /** The single process-wide instance; building it touches the Keystore, so it is created once. */
    companion object {
        /** File name of the encrypted preferences (lands as shared_prefs/msgr.device.xml, ciphertext only). */
        const val PREFS_NAME = "msgr.device"
        private const val KEY_ACI = "device.aci"
        private const val KEY_DEVICE_ID = "device.deviceId"
        private const val KEY_PASSWORD = "device.password"
        private const val KEY_IDENTITY_KEY_PAIR = "device.identityKeyPair"
        private const val KEY_REGISTRATION_ID = "device.registrationId"
        private const val KEY_DB_KEY_WRAPPED = "db.key.wrapped"
        private const val KEY_DB_KEY_IV = "db.key.iv"
        private const val KEY_INVALID = "device.invalid"
        private const val KEY_RECOVERY_KEY = "backup.recoveryKey"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding.complete"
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
         * AES256_GCM master key in the Android Keystore, StrongBox-backed where the device has a StrongBox (also the
         * key of MsgrSettingsStore's file). The
         * software fallback is deliberate and documented by the spec: devices (and every emulator) without a
         * StrongBox secure element throw StrongBoxUnavailableException at key generation, and the credential must
         * still be stored — so we fall back to the regular (TEE or software) Keystore, which still keeps the key
         * material out of the app's process and off disk in plaintext.
         */
        // detekt InstanceOfCheckForException: minSdk 26 predates StrongBoxUnavailableException (API 28), so a
        // dedicated catch clause would name a class that does not exist on those devices; the guarded `is` is the
        // only safe shape.
        @Suppress("InstanceOfCheckForException")
        internal fun masterKey(context: Context): MasterKey = try {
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

/** msgr.db's 32-byte key encrypted under the Keystore key "msgr.db" (AES-256-GCM): ciphertext+tag and its IV. */
class WrappedDbKey(
    val blob: ByteArray,
    val iv: ByteArray,
) {
    /** Sizes only: even wrapped key material stays out of logs. */
    override fun toString(): String = "WrappedDbKey(blobBytes=${blob.size}, ivBytes=${iv.size})"
}
