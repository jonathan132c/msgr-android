package app.msgr.android.device

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import app.msgr.core.settings.AppearanceSetting

/**
 * A synchronous copy of msgr.db's appearance row (MSGR-25.2-ANDROID review round 1), so MainActivity's FIRST frame is
 * already drawn in the saved theme: msgr.db opens off the main thread (SQLCipher + Keystore), and resolving the unread
 * choice as System drew a saved Dark/Light user's whole shell in the device palette first, then flipped it. msgr.db
 * stays the source of truth — the copy is rewritten from every value read from it, and a missing or unreadable copy
 * reads null (resolved as System, as before). Plain SharedPreferences "msgr.appearance", not the encrypted
 * msgr.settings: opening that is Keystore IPC, never for a first frame, and a theme choice is no message content.
 */
object AppearanceMirror {
    /** File name of the preferences (shared_prefs/msgr.appearance.xml; excluded from backup like every domain). */
    const val PREFS_NAME = "msgr.appearance"
    private const val KEY_APPEARANCE = "appearance"

    /** The last choice read from msgr.db, or null when none was ever mirrored. */
    fun read(context: Context): AppearanceSetting? {
        val stored = prefs(context).getString(KEY_APPEARANCE, null)
        return AppearanceSetting.fromStored(stored)
    }

    /** Mirrors [value], read from msgr.db; apply(): a lost copy only costs one launch's first frame. */
    fun write(
        context: Context,
        value: AppearanceSetting,
    ) {
        val prefs = prefs(context)
        if (prefs.getString(KEY_APPEARANCE, null) != value.stored) {
            prefs.edit { putString(KEY_APPEARANCE, value.stored) }
        }
    }

    /** Drops the copy (a deleted msgr.db takes its mirror with it). */
    @VisibleForTesting
    fun clearForTest(context: Context) {
        prefs(context).edit(commit = true) { clear() }
    }

    private fun prefs(context: Context): SharedPreferences {
        val app = context.applicationContext
        return app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}
