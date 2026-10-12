// Same deliberate use of the deprecated EncryptedSharedPreferences as DeviceCredentialStore (see its header):
// the deprecation is suppressed for THIS file only, keeping allWarningsAsErrors on everywhere else.
@file:Suppress("DEPRECATION")

package app.msgr.android.device

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import app.msgr.core.messaging.MessagingPrefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The app's user settings (MSGR-3.5-ANDROID) in EncryptedSharedPreferences "msgr.settings", encrypted under the same
 * Android-Keystore master key as the device credential: even a folder name or a toggle never lands on disk in
 * plaintext. Holds the chat list's selected folder chip, the block_screenshots flag (default off), and the
 * read_receipts and typing_indicators flags :core's messaging rules read through [MessagingPrefs] (both default on;
 * MSGR-3.6-ANDROID). The screen that changes them is MSGR-3.8-ANDROID.
 */
class MsgrSettingsStore @VisibleForTesting internal constructor(
    private val prefs: SharedPreferences,
) : MessagingPrefs {
    private val blockScreenshotsFlow = MutableStateFlow(prefs.getBoolean(KEY_BLOCK_SCREENSHOTS, false))
    private val readReceiptsFlow = MutableStateFlow(prefs.getBoolean(KEY_READ_RECEIPTS, true))
    private val typingIndicatorsFlow = MutableStateFlow(prefs.getBoolean(KEY_TYPING_INDICATORS, true))

    /** [readReceipts] as observable state. */
    val readReceiptsState: StateFlow<Boolean> = readReceiptsFlow.asStateFlow()

    /** [typingIndicators] as observable state. */
    val typingIndicatorsState: StateFlow<Boolean> = typingIndicatorsFlow.asStateFlow()

    /** read_receipts: send a read receipt when a message is shown (default on). */
    override fun readReceipts(): Boolean = readReceiptsFlow.value

    /** Sets [readReceipts]; commit() so the very next receipt decision sees it. */
    fun setReadReceipts(enabled: Boolean) {
        prefs.edit(commit = true) { putBoolean(KEY_READ_RECEIPTS, enabled) }
        readReceiptsFlow.value = enabled
    }

    /** typing_indicators: send typing started/stopped while composing (default on). */
    override fun typingIndicators(): Boolean = typingIndicatorsFlow.value

    /** Sets [typingIndicators]; commit() so the very next keystroke sees it. */
    fun setTypingIndicators(enabled: Boolean) {
        prefs.edit(commit = true) { putBoolean(KEY_TYPING_INDICATORS, enabled) }
        typingIndicatorsFlow.value = enabled
    }

    /**
     * [blockScreenshots] as observable state: the shell root follows it, so FLAG_SECURE is set or cleared the moment
     * the setting changes rather than on the next activity recreation (a stale "on" would otherwise fail open).
     */
    val blockScreenshotsState: StateFlow<Boolean> = blockScreenshotsFlow.asStateFlow()

    /** The persisted key of the chat list's selected chip (ChatFilter.key), or null before the first choice. */
    fun selectedFolderChip(): String? = prefs.getString(KEY_SELECTED_FOLDER_CHIP, null)

    /** Remembers the chat list's selected chip; apply(): losing one chip choice to a crash costs nothing. */
    fun setSelectedFolderChip(key: String) = prefs.edit { putString(KEY_SELECTED_FOLDER_CHIP, key) }

    /** True when every screen of the shell must set FLAG_SECURE (no screenshots, blank recents thumbnail). */
    fun blockScreenshots(): Boolean = blockScreenshotsFlow.value

    /** Sets [blockScreenshots]; commit() so the next screen to read it sees the new value, then tells observers. */
    fun setBlockScreenshots(block: Boolean) {
        prefs.edit(commit = true) { putBoolean(KEY_BLOCK_SCREENSHOTS, block) }
        blockScreenshotsFlow.value = block
    }

    /** Removes every setting, back to the defaults (tests start and end here). */
    @VisibleForTesting
    fun clearForTest() {
        prefs.edit(commit = true) { clear() }
        blockScreenshotsFlow.value = false
        readReceiptsFlow.value = true
        typingIndicatorsFlow.value = true
    }

    /** The single process-wide instance; building it touches the Keystore, so it is created once. */
    companion object {
        /** File name of the encrypted preferences (lands as shared_prefs/msgr.settings.xml, ciphertext only). */
        const val PREFS_NAME = "msgr.settings"
        private const val KEY_SELECTED_FOLDER_CHIP = "chatlist.selectedFolderChip"
        private const val KEY_BLOCK_SCREENSHOTS = "privacy.blockScreenshots"
        private const val KEY_READ_RECEIPTS = "privacy.readReceipts"
        private const val KEY_TYPING_INDICATORS = "privacy.typingIndicators"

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
