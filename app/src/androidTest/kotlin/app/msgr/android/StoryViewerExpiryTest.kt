package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.stories.StoryViewerRoute
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.stories.StoryRules
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-23.11-ANDROID AC6: a story that expires while the viewer shows it is SKIPPED (a timer expiry — distinct from an
 * explicit Close: no tap, no action, only the route's clock passing its expires_at) to the next unexpired story, and
 * the viewer closes once every remaining story has expired. One clock drives the route and StoryExpiryRunner; the
 * compose clock is held and stepped a frame at a time, so the 5 s story timer never runs out on its own here.
 */
@RunWith(AndroidJUnit4::class)
class StoryViewerExpiryTest {
    private val compose = createComposeRule()
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(scale)
            .around(compose)

    private val start = System.currentTimeMillis()

    @Volatile
    private var now = start
    private var closes = 0

    @Before
    fun pinExpiryClock() {
        StoryExpiryRunner.clock = { now }
    }

    @After
    fun restoreExpiryClock() {
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    @Test
    fun theCurrentStoryIsSkippedWhenItExpiresAndTheViewerClosesWhenNoneRemain() {
        scale.set("1")
        seedViewerConversations()
        // A expires one minute from now; B an hour after it was posted plus 24 h.
        val expiring = textStory(VIEWER_MARA, start - StoryRules.LIFETIME_MS + MINUTE_MS, "Leaving in a minute.")
        val later = textStory(VIEWER_MARA, start - HOUR_MS, "Still here.")
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                val dao = MsgrDb.get(targetContext()).stories
                check(dao.insert(expiring) && dao.insert(later)) { "seed refused" }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MsgrTheme { StoryViewerRoute(VIEWER_MARA, { closes++ }, {}, clock = { now }) }
        }
        compose.awaitHeld(hasTestTag(StoryViewerTags.TEXT) and hasText("Leaving in a minute."))
        assertEquals("opened at A", "23 h ago · 1 of 2", compose.subtitleText())

        now = expiring.expiresAt
        compose.awaitHeld(hasTestTag(StoryViewerTags.TEXT) and hasText("Still here."))
        compose.onNode(hasTestTag(StoryViewerTags.TEXT) and hasText("Leaving in a minute.")).assertDoesNotExist()
        assertEquals("closes so far", 0, closes)

        now = later.expiresAt
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            closes == 1
        }
    }

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}
