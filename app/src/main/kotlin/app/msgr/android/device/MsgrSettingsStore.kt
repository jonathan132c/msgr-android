// Same deliberate use of the deprecated EncryptedSharedPreferences as DeviceCredentialStore (see its header):
// the deprecation is suppressed for THIS file only, keeping allWarningsAsErrors on everywhere else.
@file:Suppress("DEPRECATION")

package app.msgr.android.device

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The app's UI preferences (MSGR-3.5-ANDROID) in EncryptedSharedPreferences "msgr.settings", encrypted under the same
 * Android-Keystore master key as the device credential: even a folder name never lands on disk in plaintext. Holds
 * only the chat list's selected folder chip. block_screenshots moved to msgr.db's settings table in MSGR-3.8-ANDROID
 * (app.msgr.core.settings.Settings), next to every other privacy setting; 3.5 shipped no switch that could have set
 * it, so no value needed migrating.
 */
class MsgrSettingsStore @VisibleForTesting internal constructor(
    private val prefs: SharedPreferences,
) {
    /** The persisted key of the chat list's selected chip (ChatFilter.key), or null before the first choice. */
    fun selectedFolderChip(): String? = prefs.getString(KEY_SELECTED_FOLDER_CHIP, null)

    /** Remembers the chat list's selected chip; apply(): losing one chip choice to a crash costs nothing. */
    fun setSelectedFolderChip(key: String) = prefs.edit { putString(KEY_SELECTED_FOLDER_CHIP, key) }

    /** Removes every preference, back to the defaults (tests start and end here). */
    @VisibleForTesting
    fun clearForTest() {
        prefs.edit(commit = true) { clear() }
    }

    /** The single process-wide instance; building it touches the Keystore, so it is created once. */
    companion object {
        /** File name of the encrypted preferences (lands as shared_prefs/msgr.settings.xml, ciphertext only). */
        const val PREFS_NAME = "msgr.settings"
        private const val KEY_SELECTED_FOLDER_CHIP = "chatlist.selectedFolderChip"

        @Volatile
        private var instance: MsgrSettingsStore? = null

        /** The store if something has already opened it, else null; never touches the Keystore. */
        fun peek(): MsgrSettingsStore? = instance

        /** [get] off the main thread: opening the file is Keystore IPC plus disk I/O, never for a composition. */
        suspend fun load(
            context: Context,
            io: CoroutineDispatcher = Dispatchers.IO,
        ): MsgrSettingsStore = instance ?: withContext(io) { get(context) }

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
