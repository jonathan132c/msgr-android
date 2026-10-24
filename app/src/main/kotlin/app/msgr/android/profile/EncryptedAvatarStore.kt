// androidx.security:security-crypto 1.1.0 deprecates EncryptedFile/MasterKey upstream; the avatar cache uses exactly
// the storage MSGR-5.4-ANDROID's attachments use (EncryptedFile on the device MasterKey), so the deprecation is
// suppressed for THIS file only, keeping allWarningsAsErrors on everywhere else.
@file:Suppress("DEPRECATION")

package app.msgr.android.profile

import android.content.Context
import androidx.security.crypto.EncryptedFile
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.core.profile.AvatarCache
import app.msgr.core.profile.ProfileCipher
import java.io.File
import java.io.IOException

/**
 * Decrypted profile avatars at rest (MSGR-2.8-ANDROID): one androidx.security.crypto [EncryptedFile] per account under
 * filesDir/avatars/<aci>, on the same Keystore MasterKey as the attachments — so no avatar plaintext touches disk.
 * Blocking file I/O: call it off the main thread.
 */
class EncryptedAvatarStore(
    context: Context,
) : AvatarCache {
    private val app = context.applicationContext
    private val root = File(app.filesDir, ROOT)

    override fun put(
        aci: String,
        jpeg: ByteArray,
    ): String {
        val target = file(aci)
        root.mkdirs()
        // EncryptedFile refuses to overwrite: a new avatar replaces the earlier copy.
        target.delete()
        encrypted(target).openFileOutput().use { it.write(jpeg) }
        return target.name
    }

    override fun delete(aci: String) {
        file(aci).delete()
    }

    override fun contains(aci: String): Boolean = file(aci).isFile

    /** [aci]'s cached avatar, decrypted into memory, or null when none is cached or it cannot be read. */
    fun read(aci: String): ByteArray? {
        val target = file(aci)
        if (!target.isFile) return null
        return try {
            encrypted(target).openFileInput().use { input ->
                val bytes = input.readBytes()
                bytes.takeIf { it.size <= ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES }
            }
        } catch (_: IOException) {
            null
        } catch (_: java.security.GeneralSecurityException) {
            null
        }
    }

    private fun file(aci: String): File {
        require(ACI.matches(aci)) { "bad account id" }
        return File(root, aci)
    }

    private fun encrypted(file: File): EncryptedFile {
        val scheme = EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
        return EncryptedFile.Builder(app, file, DeviceCredentialStore.masterKey(app), scheme).build()
    }

    private companion object {
        const val ROOT = "avatars"
        val ACI = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
