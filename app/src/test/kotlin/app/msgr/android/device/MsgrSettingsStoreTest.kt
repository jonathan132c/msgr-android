package app.msgr.android.device

import android.content.SharedPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The chip preference, the only thing MsgrSettingsStore still holds: block_screenshots moved to msgr.db's settings
 * table in MSGR-3.8-ANDROID (pinned by :core's SettingsTest and the instrumented SettingsDaoTest).
 */
class MsgrSettingsStoreTest {
    @Test
    fun `the selected chip is absent until chosen, then round-trips`() {
        val prefs = MapPreferences()
        val store = MsgrSettingsStore(prefs)
        assertEquals(null, store.selectedFolderChip(), "before any choice: ${store.selectedFolderChip()}")

        store.setSelectedFolderChip("folder:Work")

        assertEquals("folder:Work", store.selectedFolderChip(), "after choosing: ${store.selectedFolderChip()}")
        assertEquals(mapOf("chatlist.selectedFolderChip" to "folder:Work"), prefs.values, "persisted ${prefs.values}")
    }

    @Test
    fun `clearForTest removes the chip`() {
        val store = MsgrSettingsStore(MapPreferences(mutableMapOf("chatlist.selectedFolderChip" to "unread")))
        store.clearForTest()
        assertEquals(null, store.selectedFolderChip(), "after clear: ${store.selectedFolderChip()}")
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
