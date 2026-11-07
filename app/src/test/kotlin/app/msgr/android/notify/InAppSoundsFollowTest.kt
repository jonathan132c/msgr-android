package app.msgr.android.notify

import app.msgr.core.settings.SettingKeys
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-20.4-ANDROID's production binding on the JVM: [MessageSounds.follow] over a [Settings] whose storage re-emits
 * on every write like msgr.db's SettingsDao, read by a player built as production builds it
 * (`soundsEnabled = MessageSounds::inAppSoundsOn`). Each toggle is awaited on the followed flow's own emission —
 * never a sleep — and then the very next tone must honor it, so a binding that cached the first read goes red at the
 * off step.
 */
class InAppSoundsFollowTest {
    /** The settings table as an in-memory map, re-emitted on every write. */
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

    private class RecordingOutput : MessageSoundOutput {
        var incoming = 0
        var outgoing = 0

        override fun incoming() {
            incoming++
        }

        override fun outgoing() {
            outgoing++
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val output = RecordingOutput()
    private var now = 10_000L
    private val player =
        MessageSoundPlayer(output, ringerNormal = { true }, now = { now }, soundsEnabled = MessageSounds::inAppSoundsOn)

    @AfterEach
    fun stopFollowing() {
        // Leave the process-wide switch on (its default) for any later test in this JVM, then stop the follower.
        runBlocking { MessageSounds.follow(Settings(MapStorage()), scope) }
        scope.cancel()
    }

    private fun arrival() = player.incoming(muted = false, isGroup = false, mentionsSelf = false, locked = false)

    /** Follows [settings] as Messaging.build does; the flow the switch now reads. */
    private fun follow(settings: Settings): StateFlow<Boolean> {
        runBlocking { MessageSounds.follow(settings, scope) }
        return checkNotNull(MessageSounds.followedInAppSounds) { "follow left nothing to read" }
    }

    private fun StateFlow<Boolean>.await(value: Boolean) = runBlocking {
        withTimeout(FOLLOW_TIMEOUT_MS) { first { it == value } }
    }

    @Test
    fun `a switch stored off before the runtime was built is honored by the very first tone`() {
        val settings = Settings(MapStorage(mapOf(SettingKeys.IN_APP_SOUNDS to "false")))

        runBlocking { MessageSounds.follow(settings, scope) }

        assertEquals(false, MessageSounds.inAppSoundsOn(), "the switch right after follow returned")
        assertEquals(false, arrival(), "the first arrival")
        assertEquals(false, player.sentText("hi", editing = false), "the first sent text")
        assertEquals(0, output.incoming + output.outgoing, "tones played")
    }

    @Test
    fun `on, off, on through the Settings write path each hold for the next tone without a relaunch`() {
        val settings = Settings(MapStorage())
        val followed = follow(settings)

        val steps =
            listOf(true, false, true).map { on ->
                runBlocking { settings.setInAppSounds(on) }
                followed.await(on)
                now += WINDOW_PASSED_MS
                Triple(MessageSounds.inAppSoundsOn(), arrival(), player.sentText("hello", editing = false))
            }

        assertEquals(
            listOf(Triple(true, true, true), Triple(false, false, false), Triple(true, true, true)),
            steps,
            "(switch, incoming played, outgoing played) per step on, off, on",
        )
        assertEquals(2, output.incoming, "incoming plays")
        assertEquals(2, output.outgoing, "outgoing plays")
    }

    @Test
    fun `before any runtime follows msgr_db the tones play, as MSGR-20_1 did`() {
        val followed = follow(Settings(MapStorage()))

        assertEquals(true, followed.value, "a missing in_app_sounds row")
        assertEquals(true, MessageSounds.inAppSoundsOn(), "the switch over an empty settings table")
    }

    private companion object {
        /** A generous bound on the follower seeing a write; a failure names the step rather than hanging. */
        const val FOLLOW_TIMEOUT_MS = 5_000L

        /** Past the 1,000 ms incoming window, so coalescing never explains a silent step. */
        const val WINDOW_PASSED_MS = 5_000L
    }
}
