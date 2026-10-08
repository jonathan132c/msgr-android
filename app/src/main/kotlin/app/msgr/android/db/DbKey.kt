package app.msgr.android.db

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.device.WrappedDbKey
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * msgr.db's database key (MSGR-3.3-ANDROID): 32 SecureRandom bytes generated on the first open, persisted ONLY
 * wrapped (AES-256-GCM) under the Android-Keystore key [KEYSTORE_ALIAS], in DeviceCredentialStore's msgr.device
 * preferences. The raw key exists only in memory, returned by [unwrap] to the one caller that keys SQLCipher.
 *
 * The Keystore key needs no user authentication, so background message delivery can open the database while the
 * device is locked; StrongBox is requested and falls back to the TEE/software Keystore where there is none (every
 * emulator), exactly as DeviceCredentialStore's master key does.
 */
object DbKey {
    /** Alias of the AES-256-GCM wrapping key in the AndroidKeyStore. */
    const val KEYSTORE_ALIAS = "msgr.db"

    /** Raw database key length: a 256-bit SQLCipher key. */
    const val KEY_BYTES = 32

    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val AES_KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private val random = SecureRandom()

    /**
     * The raw database key: unwrapped from [store] when one is stored, otherwise generated, wrapped and persisted
     * (and only returned once the wrapped copy is committed, so a key is never used that could be lost).
     */
    fun unwrap(store: DeviceCredentialStore): ByteArray {
        val wrapped = store.wrappedDbKey() ?: return generate(store)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(GCM_TAG_BITS, wrapped.iv))
        return cipher.doFinal(wrapped.blob)
    }

    /** Deletes the wrapping key from the Keystore; only alongside deleting the database it protects. */
    fun deleteWrappingKey() {
        keyStore().deleteEntry(KEYSTORE_ALIAS)
    }

    private fun generate(store: DeviceCredentialStore): ByteArray {
        val raw = ByteArray(KEY_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // The Keystore picks a fresh random IV for every encryption (randomized encryption is required).
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val wrapped = WrappedDbKey(blob = cipher.doFinal(raw), iv = cipher.iv)
        check(store.saveWrappedDbKey(wrapped)) { "could not persist the wrapped database key" }
        return raw
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun wrappingKey(): SecretKey {
        val existing = keyStore().getKey(KEYSTORE_ALIAS, null) as SecretKey?
        return existing ?: createWrappingKey()
    }

    /** Same StrongBox-then-fallback shape (and the same reasons) as DeviceCredentialStore.masterKey. */
    // detekt InstanceOfCheckForException: minSdk 26 predates StrongBoxUnavailableException (API 28), so a
    // dedicated catch clause would name a class that does not exist on those devices; the guarded `is` is the
    // only safe shape.
    @Suppress("InstanceOfCheckForException")
    private fun createWrappingKey(): SecretKey = try {
        generateWrappingKey(strongBox = true)
    } catch (e: ProviderException) {
        // StrongBoxUnavailableException (API 28+) is a ProviderException; anything else is a real failure.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && e is StrongBoxUnavailableException) {
            generateWrappingKey(strongBox = false)
        } else {
            throw e
        }
    } catch (e: GeneralSecurityException) {
        if (e.cause is ProviderException) generateWrappingKey(strongBox = false) else throw e
    }

    private fun generateWrappingKey(strongBox: Boolean): SecretKey {
        val spec =
            KeyGenParameterSpec
                .Builder(KEYSTORE_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(AES_KEY_BITS)
                // Background delivery must open msgr.db with the screen locked: no user-authentication binding.
                .setUserAuthenticationRequired(false)
                .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(strongBox) }
                .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(spec)
        return generator.generateKey()
    }
}
