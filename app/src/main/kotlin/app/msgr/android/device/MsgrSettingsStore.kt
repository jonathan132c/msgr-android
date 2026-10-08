// Same deliberate use of the deprecated EncryptedSharedPreferences as DeviceCredentialStore (see its header):
// the deprecation is suppressed for THIS file only, keeping allWarningsAsErrors on everywhere else.
@file:Suppress("DEPRECATION")

package app.msgr.android.device

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences

/**
 * The app's user settings (MSGR-3.5-ANDROID) in EncryptedSharedPreferences "msgr.settings", encrypted under the same
 * Android-Keystore master key as the device credential: even a folder name or a toggle never lands on disk in
 * plaintext. Holds the chat list's selected folder chip and the block_screenshots flag (default off; the setting
 * that turns it on is MSGR-3.8-ANDROID).
 */
class MsgrSettingsStore private constructor(
    private val prefs: SharedPreferences,
) {
    /** The persisted key of the chat list's selected chip (ChatFilter.key), or null before the first choice. */
    fun selectedFolderChip(): String? = prefs.getString(KEY_SELECTED_FOLDER_CHIP, null)

    /** Remembers the chat list's selected chip; apply(): losing one chip choice to a crash costs nothing. */
    fun setSelectedFolderChip(key: String) = prefs.edit { putString(KEY_SELECTED_FOLDER_CHIP, key) }

    /** True when every screen of the shell must set FLAG_SECURE (no screenshots, blank recents thumbnail). */
    fun blockScreenshots(): Boolean = prefs.getBoolean(KEY_BLOCK_SCREENSHOTS, false)

    /** Sets [blockScreenshots]; commit() so the next screen to read it sees the new value. */
    fun setBlockScreenshots(block: Boolean) = prefs.edit(commit = true) { putBoolean(KEY_BLOCK_SCREENSHOTS, block) }

    /** Removes every setting, back to the defaults (tests start and end here). */
    @VisibleForTesting
    fun clearForTest() = prefs.edit(commit = true) { clear() }

    /** The single process-wide instance; building it touches the Keystore, so it is created once. */
    companion object {
        /** File name of the encrypted preferences (lands as shared_prefs/msgr.settings.xml, ciphertext only). */
        const val PREFS_NAME = "msgr.settings"
        private const val KEY_SELECTED_FOLDER_CHIP = "chatlist.selectedFolderChip"
        private const val KEY_BLOCK_SCREENSHOTS = "privacy.blockScreenshots"

        @Volatile
        private var instance: MsgrSettingsStore? = null

        /** Returns the store, creating the encrypted file on first use. */
        fun get(context: Context): MsgrSettingsStore = instance ?: synchronized(this) {
            instance ?: MsgrSettingsStore(open(context.applicationContext)).also { instance = it }
        }

        private fun open(context: Context): SharedPreferences = EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            DeviceCredentialStore.masterKey(context),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
}
