package app.msgr.android.device

import android.content.SharedPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** block_screenshots as observable state: the shell root follows it, so a write must reach observers at once. */
class MsgrSettingsStoreTest {
    @Test
    fun `blockScreenshotsState starts from the stored value`() {
        val store = MsgrSettingsStore(MapPreferences(mutableMapOf("privacy.blockScreenshots" to true)))
        assertEquals(true, store.blockScreenshotsState.value, "initial state: ${store.blockScreenshotsState.value}")
    }

    @Test
    fun `setBlockScreenshots updates the observable state both ways`() {
        val prefs = MapPreferences()
        val store = MsgrSettingsStore(prefs)
        assertEquals(false, store.blockScreenshotsState.value, "default: ${store.blockScreenshotsState.value}")
        store.setBlockScreenshots(true)
        assertEquals(true, store.blockScreenshotsState.value, "after on: ${store.blockScreenshotsState.value}")
        assertEquals(true, prefs.getBoolean("privacy.blockScreenshots", false), "persisted: ${prefs.values}")
        store.setBlockScreenshots(false)
        assertEquals(false, store.blockScreenshotsState.value, "after off: ${store.blockScreenshotsState.value}")
    }

    @Test
    fun `read receipts and typing indicators default on and persist when turned off`() {
        val prefs = MapPreferences()
        val store = MsgrSettingsStore(prefs)
        assertEquals(true, store.readReceipts(), "read receipts default")
        assertEquals(true, store.typingIndicators(), "typing indicators default")

        store.setReadReceipts(false)
        store.setTypingIndicators(false)

        assertEquals(false, store.readReceipts(), "read receipts after off")
        assertEquals(false, store.typingIndicatorsState.value, "typing state after off")
        assertEquals(false, prefs.values["privacy.readReceipts"], "persisted read receipts: ${prefs.values}")
        assertEquals(false, prefs.values["privacy.typingIndicators"], "persisted typing: ${prefs.values}")
        val reopened = MsgrSettingsStore(prefs)
        assertEquals(false, reopened.readReceiptsState.value, "read receipts after reopen")
        assertEquals(false, reopened.typingIndicators(), "typing indicators after reopen")
    }

    @Test
    fun `clearForTest resets the observable state to the default`() {
        val store = MsgrSettingsStore(MapPreferences())
        store.setBlockScreenshots(true)
        store.setReadReceipts(false)
        store.setTypingIndicators(false)
        store.clearForTest()
        assertEquals(false, store.blockScreenshotsState.value, "after clear: ${store.blockScreenshotsState.value}")
        assertEquals(true, store.readReceipts(), "read receipts after clear")
        assertEquals(true, store.typingIndicators(), "typing indicators after clear")
    }
}

/** An in-memory SharedPreferences: the encrypted file needs the Android Keystore, which a JVM test does not have. */
private class MapPreferences(
    val values: MutableMap<String, Any?> = mutableMapOf(),
) : SharedPreferences {
    override fun getAll(): Map<String, *> = values.toMap()

    override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? {
        val stored = values[key] as? Set<String>
        return stored ?: defValues
    }

    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = key in values

    override fun edit(): SharedPreferences.Editor = MapEditor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) = Unit

    private inner class MapEditor : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { pending[key] = value }

        override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values }

        override fun putInt(key: String, value: Int) = apply { pending[key] = value }

        override fun putLong(key: String, value: Long) = apply { pending[key] = value }

        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }

        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }

        override fun remove(key: String) = apply { pending[key] = null }

        override fun clear() = apply { clear = true }

        override fun commit(): Boolean {
            if (clear) values.clear()
            pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
