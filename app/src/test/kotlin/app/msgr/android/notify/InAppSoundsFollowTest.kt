package app.msgr.android.notify

import app.msgr.android.messaging.followMessagingSettings
import app.msgr.core.messaging.SettingsMessagingPrefs
import app.msgr.core.settings.SettingKeys
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-20.4-ANDROID's production binding on the JVM: [MessageSounds.follow] over a [Settings] whose storage re-emits
 * on every write like msgr.db's SettingsDao, read by a player built as production builds it
 * (`soundsEnabled = MessageSounds::inAppSoundsOn`). Each toggle is awaited on the followed flow's own emission —
 * never a sleep — and then the very next tone must honor it, so a binding that cached the first read goes red at the
 * off step.
 */
class InAppSoundsFollowTest {
    /**
     * The settings table as an in-memory map, re-emitted on every write. [collections] counts how often [values] is
     * collected — each collection of SettingsDao's flow is its own query chain over msgr.db (MSGR-11.137-ANDROID).
     */
    private class MapStorage(
        initial: Map<String, String?> = emptyMap(),
    ) : SettingsStorage {
        val rows = MutableStateFlow(initial)
        val collections = AtomicInteger()
        override val values: Flow<Map<String, String?>> =
            flow {
                collections.incrementAndGet()
                emitAll(rows)
            }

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

    private val followerJob = SupervisorJob()
    private val scope = CoroutineScope(followerJob + Dispatchers.Default)
    private val previousSoundsOn = MessageSounds.inAppSoundsOn()
    private val output = RecordingOutput()
    private var now = 10_000L
    private val player =
        MessageSoundPlayer(output, ringerNormal = { true }, now = { now }, soundsEnabled = MessageSounds::inAppSoundsOn)

    @AfterEach
    fun stopFollowing() {
        runBlocking {
            try {
                // Restore the process-wide switch, then wait until every owned follower has stopped.
                withTimeout(FOLLOW_TIMEOUT_MS) {
                    val storage = MapStorage(mapOf(SettingKeys.IN_APP_SOUNDS to previousSoundsOn.toString()))
                    MessageSounds.follow(Settings(storage), scope)
                }
            } finally {
                withTimeout(STOP_FOLLOWERS_TIMEOUT_MS) { followerJob.cancelAndJoin() }
            }
        }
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

    /** What the screenshot-flag follower would publish now: the current value of the shared snapshot's flow. */
    private fun SettingsMessagingPrefs.allowsScreenshots() = runBlocking {
        withTimeout(FOLLOW_TIMEOUT_MS) { screenshotsAllowed.first() }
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
    fun `the runtime settings followers share one subscription to the settings table`() {
        // MSGR-11.137-ANDROID (MSGR-20.4 review nit): Messaging.build's wiring opened storage.values twice — once for
        // SettingsMessagingPrefs, once for MessageSounds — and awaited a second first read. Red against that wiring.
        // MSGR-11.159-ANDROID: the same subscription must still supply Stories' initial value and later writes.
        // MSGR-33.6-ANDROID: and the screenshot-flag follower's view of Block screenshots (`screenshotsAllowed`)
        // is read from that same snapshot too, so attaching it never opens a second collection.
        val storage =
            MapStorage(
                mapOf(
                    SettingKeys.IN_APP_SOUNDS to "false",
                    SettingKeys.READ_RECEIPTS to "false",
                    SettingKeys.TYPING_INDICATORS to "false",
                    SettingKeys.STORIES to "false",
                    SettingKeys.BLOCK_SCREENSHOTS to "true",
                ),
            )
        val settings = Settings(storage)

        val prefs = runBlocking { withTimeout(FOLLOW_TIMEOUT_MS) { followMessagingSettings(settings, scope) } }

        assertEquals(1, storage.collections.get(), "collections of the settings table")
        assertEquals(false, prefs.allowsScreenshots(), "the screenshot flag right after the followers returned")
        assertEquals(false, prefs.readReceipts(), "read_receipts right after the followers returned")
        assertEquals(false, prefs.typingIndicators(), "typing_indicators right after the followers returned")
        assertEquals(false, prefs.stories(), "Stories right after the followers returned")
        assertEquals(false, MessageSounds.inAppSoundsOn(), "the switch right after the followers returned")
        assertEquals(false, arrival(), "the first arrival")

        val followed = checkNotNull(MessageSounds.followedInAppSounds) { "nothing followed" }
        for (on in listOf(true, false, true)) {
            runBlocking {
                settings.setReadReceipts(on)
                settings.setTypingIndicators(on)
                settings.setInAppSounds(on)
                settings.setBlockScreenshots(!on)
                // Write Stories last: seeing it change proves the shared snapshot contains the earlier writes.
                settings.setStories(on)
                withTimeout(FOLLOW_TIMEOUT_MS) { prefs.awaitStories(on) }
            }
            followed.await(on)
            now += WINDOW_PASSED_MS
            assertEquals(on, prefs.allowsScreenshots(), "the screenshot flag after writing block_screenshots=${!on}")
            assertEquals(on, prefs.readReceipts(), "read_receipts after writing $on")
            assertEquals(on, prefs.typingIndicators(), "typing_indicators after writing $on")
            assertEquals(on, prefs.stories(), "Stories after writing $on")
            assertEquals(on, MessageSounds.inAppSoundsOn(), "sounds after writing $on")
            assertEquals(on, arrival(), "an arrival after writing $on")
            assertEquals(1, storage.collections.get(), "collections after writing $on")
        }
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

        /** Bound cleanup too, so a failed test cannot leave a live settings follower for the next case. */
        const val STOP_FOLLOWERS_TIMEOUT_MS = 5_000L

        /** Past the 1,000 ms incoming window, so coalescing never explains a silent step. */
        const val WINDOW_PASSED_MS = 5_000L
    }
}
