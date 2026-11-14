package app.msgr.android.messaging

import app.msgr.core.messaging.SettingsMessagingPrefs
import app.msgr.core.settings.PrivacySettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.156-ANDROID: Privacy's SECOND Stories clear ([clearOnceOff]) over the production follower binding
 * ([SettingsMessagingPrefs.awaitStories] / [SettingsMessagingPrefs.stories], the values the story gate reads): it
 * waits while the follower still reads on, clears exactly once after it reads off, and never clears when the switch
 * reads on again by the time the wait is over (a quick off → on).
 */
class StoriesClearOnceOffTest {
    private val followed = MutableStateFlow(PrivacySettings.DEFAULTS.copy(stories = true))
    private val prefs = SettingsMessagingPrefs.of(followed)
    private var clears = 0

    private fun stories(on: Boolean) {
        followed.value = followed.value.copy(stories = on)
    }

    @Test
    fun `no clear while the follower reads on, exactly one once it reads off`() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Boolean>()
        launch {
            val cleared =
                clearOnceOff(
                    awaitOff = {
                        waiting.complete(Unit)
                        prefs.awaitStories(false)
                    },
                    storiesOn = prefs::stories,
                    clear = { clears++ },
                )
            result.complete(cleared)
        }
        waiting.await()

        assertEquals(0, clears, "clears while the follower still reads on")
        assertEquals(false, result.isCompleted, "the second clear finished before the follower read off")

        stories(false)

        assertEquals(true, result.await(), "cleared")
        assertEquals(1, clears, "clears once the follower reads off")
    }

    @Test
    fun `a follower that already reads off clears at once`() = runBlocking {
        stories(false)

        val cleared = clearOnceOff({ prefs.awaitStories(false) }, prefs::stories) { clears++ }

        assertEquals(true, cleared, "cleared")
        assertEquals(1, clears, "clears")
    }

    @Test
    fun `no clear when the switch reads on again by the time the wait is over`() = runBlocking {
        stories(false)

        val cleared =
            clearOnceOff(
                awaitOff = {
                    prefs.awaitStories(false)
                    // The user turned Stories back on before the second clear ran.
                    stories(true)
                },
                storiesOn = prefs::stories,
                clear = { clears++ },
            )

        assertEquals(false, cleared, "cleared")
        assertEquals(0, clears, "clears after Stories came back on")
    }
}
