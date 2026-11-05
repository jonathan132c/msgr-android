package app.msgr.android

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.notify.InAppBannerTags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-19.1-ANDROID AC4 on a device with a controlled clock: the banner's life runs on InAppBannerClock, pinned by
 * [InAppBannerRule] and moved only here, so "4 s pass" is a clock move, never a sleep. A second message from Mara
 * updates the ONE banner to "2 new messages · <latest>", Dad's replaces it; with no input it is still shown at 3,999 ms
 * and gone at 4,001 ms; a press held across the 4 s mark keeps it until release, after which the rest of its life
 * runs; Dismiss and a swipe up remove it at once with the clock untouched.
 */
@RunWith(AndroidJUnit4::class)
class InAppBannerTimerTest {
    private val mailbox = MailboxServer()
    private val banner = InAppBannerRule()
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())
            .around(banner)
            .around(compose)

    private val mara = Peer()
    private val dad = Peer()

    private fun launchOnChatList(block: () -> Unit) {
        seedDirectChat(MARA, mara, "Mara Okafor")
        seedDirectChat(DAD, dad, "Dad")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(MARA))
            block()
        }
    }

    /** Lets the host's life poll run several times at the current pinned time. */
    private fun pollLife() {
        compose.mainClock.advanceTimeBy(POLL_SPAN_MS)
        compose.waitForIdle()
    }

    /** Waits (bounded) until the banner's texts satisfy [until]; a banner mid-replacement reads as not yet. */
    private fun awaitBannerTexts(until: (List<String>) -> Boolean) {
        compose.waitUntil(ASYNC_TIMEOUT_MS) { runCatching { until(compose.bannerTexts()) }.getOrDefault(false) }
    }

    @Test
    fun aSecondMessageUpdatesTheOneBannerAndAnotherChatReplacesIt() {
        launchOnChatList {
            mailbox.deliverFrom(mara, uniqueText("first"))
            compose.awaitBanner()
            val latest = uniqueText("second")

            mailbox.deliverFrom(mara, latest)

            val grouped =
                targetContext().resources.getQuantityString(R.plurals.in_app_banner_count_latest, 2, 2, latest)
            awaitBannerTexts { it.lastOrNull() == grouped }
            compose.assertBanner("Mara Okafor", grouped)

            val fromDad = uniqueText("dad")
            mailbox.deliverFrom(dad, fromDad)

            awaitBannerTexts { it.firstOrNull() == "Dad" }
            compose.assertBanner("Dad", fromDad)
        }
    }

    @Test
    fun withNoInputItIsGoneOnceFourSecondsPassOnTheClock() {
        launchOnChatList {
            banner.time.set(START_MS)
            mailbox.deliverFrom(mara, uniqueText("expiry"))
            compose.awaitBanner()

            banner.time.set(START_MS + LIFE_MS - 1)
            pollLife()
            assertEquals("banners at 3,999 ms", 1, compose.bannerCount())

            banner.time.set(START_MS + LIFE_MS + 1)
            compose.awaitNoBanner()
        }
    }

    @Test
    fun aPressHeldAcrossTheFourSecondMarkKeepsItUntilRelease() {
        launchOnChatList {
            banner.time.set(START_MS)
            mailbox.deliverFrom(mara, uniqueText("held"))
            compose.awaitBanner()
            banner.time.set(START_MS + HELD_AT_MS)

            compose.onNodeWithTag(InAppBannerTags.BANNER).performTouchInput { down(center) }
            pollLife()
            banner.time.set(START_MS + LIFE_MS + HELD_PAST_MS)
            pollLife()
            assertEquals("banners while held past 4 s", 1, compose.bannerCount())

            compose.onNodeWithTag(InAppBannerTags.BANNER).performTouchInput { up() }
            // The release resumes the life with the 3,000 ms the hold left: shown 1 ms before, gone 1 ms after.
            val released = START_MS + LIFE_MS + HELD_PAST_MS
            banner.time.set(released + LIFE_MS - HELD_AT_MS - 1)
            pollLife()
            assertEquals("banners 1 ms before the rest of the life ran out", 1, compose.bannerCount())
            banner.time.set(released + LIFE_MS - HELD_AT_MS + 1)
            compose.awaitNoBanner()
        }
    }

    @Test
    fun dismissAndASwipeUpRemoveItAtOnceWithTheClockUntouched() {
        launchOnChatList {
            mailbox.deliverFrom(mara, uniqueText("dismiss"))
            compose.awaitBanner()
            compose.onNodeWithTag(InAppBannerTags.DISMISS).performClick()
            compose.awaitNoBanner()

            mailbox.deliverFrom(dad, uniqueText("swipe"))
            compose.awaitBanner()
            compose.onNodeWithTag(InAppBannerTags.BANNER).performTouchInput { swipeUp() }
            compose.awaitNoBanner()
            assertEquals("the clock never moved", 0L, banner.time.get())
        }
    }

    private companion object {
        const val MARA = "c-mara"
        const val DAD = "c-dad"
        const val START_MS = 100_000L
        const val LIFE_MS = 4_000L
        const val HELD_AT_MS = 1_000L
        const val HELD_PAST_MS = 2_000L

        /** Several 50 ms life polls (and a long-press timeout) of compose clock time. */
        const val POLL_SPAN_MS = 600L
    }
}
