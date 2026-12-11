package app.msgr.android.device

import app.msgr.core.camera.CameraState
import app.msgr.core.camera.FlashMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The chip preference, (MSGR-31.3-ANDROID) the camera's flash and grid choices and (MSGR-31.7-ANDROID) the cached HD
 * default: block_screenshots moved to msgr.db's settings table in MSGR-3.8-ANDROID (pinned by :core's SettingsTest and
 * the instrumented SettingsDaoTest).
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
    fun `the camera opens with Auto flash and no grid before any choice`() {
        val store = MsgrSettingsStore(MapPreferences())

        val opening = CameraState.initial(FlashMode.fromKey(store.cameraFlash()), store.cameraGrid())

        assertEquals(FlashMode.AUTO, opening.flash, "flash before any choice: ${opening.flash}")
        assertFalse(opening.grid, "grid before any choice: ${opening.grid}")
    }

    @Test
    fun `flash Off and the grid on persist across a rebuilt store`() {
        val prefs = MapPreferences()
        MsgrSettingsStore(prefs).run {
            setCameraFlash(FlashMode.OFF.key)
            setCameraGrid(true)
        }

        val rebuilt = MsgrSettingsStore(prefs)
        val opening = CameraState.initial(FlashMode.fromKey(rebuilt.cameraFlash()), rebuilt.cameraGrid())

        assertEquals(FlashMode.OFF, opening.flash, "flash after rebuild: ${opening.flash}, stored ${prefs.values}")
        assertTrue(opening.grid, "grid after rebuild: ${opening.grid}, stored ${prefs.values}")
        assertEquals(mapOf("camera.flash" to "off", "camera.grid" to true), prefs.values, "persisted ${prefs.values}")
    }

    @Test
    fun `the cached HD default is absent until a fetch stores it, then round-trips true and false`() {
        val prefs = MapPreferences()
        assertEquals(null, MsgrSettingsStore(prefs).mediaHdDefault(), "before any fetch: ${prefs.values}")

        MsgrSettingsStore(prefs).setMediaHdDefault(true)
        assertEquals(true, MsgrSettingsStore(prefs).mediaHdDefault(), "after storing true: ${prefs.values}")
        assertEquals(mapOf("media.hdDefault" to true), prefs.values, "persisted ${prefs.values}")

        MsgrSettingsStore(prefs).setMediaHdDefault(false)
        assertEquals(false, MsgrSettingsStore(prefs).mediaHdDefault(), "after storing false: ${prefs.values}")
    }

    @Test
    fun `clearForTest removes the chip`() {
        val store = MsgrSettingsStore(MapPreferences(mutableMapOf("chatlist.selectedFolderChip" to "unread")))
        store.clearForTest()
        assertEquals(null, store.selectedFolderChip(), "after clear: ${store.selectedFolderChip()}")
    }
}
