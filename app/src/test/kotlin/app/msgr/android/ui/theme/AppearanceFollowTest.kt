package app.msgr.android.ui.theme

import app.msgr.core.settings.AppearanceSetting
import app.msgr.core.settings.SettingKeys
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-25.2-ANDROID: the binding MainActivity themes from ([savedAppearance]) follows msgr.db's appearance row live,
 * so a pick applies to the running app with no relaunch. A binding that cached the first read would never deliver the
 * second value and time out here.
 */
class AppearanceFollowTest {
    private class MapStorage(
        initial: Map<String, String?> = emptyMap(),
    ) : SettingsStorage {
        val rows = MutableStateFlow(initial)
        override val values: Flow<Map<String, String?>> = rows

        override suspend fun put(
            key: String,
            value: String,
        ) = rows.update { it + (key to value) }
    }

    @Test
    fun `each stored pick reaches the followed appearance without a new subscription`() = runBlocking {
        val settings = Settings(MapStorage())
        val seen = Channel<Appearance>(Channel.UNLIMITED)
        val follower = launch { savedAppearance(settings).collect { seen.send(it) } }

        assertEquals(Appearance.System, withTimeout(WAIT_MS) { seen.receive() }, "no row: System")
        settings.setAppearance(AppearanceSetting.Light)
        assertEquals(Appearance.Light, withTimeout(WAIT_MS) { seen.receive() }, "after Light")
        settings.setAppearance(AppearanceSetting.Dark)
        assertEquals(Appearance.Dark, withTimeout(WAIT_MS) { seen.receive() }, "after Dark")
        settings.setAppearance(AppearanceSetting.System)
        assertEquals(Appearance.System, withTimeout(WAIT_MS) { seen.receive() }, "back to System")
        follower.cancel()
    }

    @Test
    fun `a stored choice is the first value, an unopened database reads System`() = runBlocking {
        val stored = Settings(MapStorage(mapOf(SettingKeys.APPEARANCE to "dark")))

        assertEquals(Appearance.Dark, savedAppearance(stored).first(), "stored dark at launch")
        assertEquals(Appearance.System, savedAppearance(null).first(), "msgr.db failed to open")
    }

    @Test
    fun `the stored choice maps onto the resolver's appearance and back`() {
        AppearanceSetting.entries.forEach { setting ->
            assertEquals(setting.name, setting.toAppearance().name, "mapped $setting")
            assertEquals(setting, setting.toAppearance().toSetting(), "round trip $setting")
        }
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
