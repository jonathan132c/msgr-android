package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.privacy.PrivacyActions
import app.msgr.android.ui.privacy.PrivacyExtras
import app.msgr.android.ui.privacy.PrivacyScreen
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.settings.FindByNumber
import app.msgr.core.settings.NumberVisibility
import app.msgr.core.settings.PrivacySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** The pure Privacy screen (MSGR-3.8-ANDROID): every node the artboard names, each row 44dp+. No DB, no network. */
@RunWith(AndroidJUnit4::class)
class PrivacyScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = CopyOnWriteArrayList<String>()

    private val actions =
        object : PrivacyActions {
            override fun onBack() {
                calls += "back"
            }

            override fun onNumberVisibility(value: NumberVisibility) {
                calls += "number:$value"
            }

            override fun onFindByNumber(value: FindByNumber) {
                calls += "find:$value"
            }

            override fun onReadReceipts(on: Boolean) {
                calls += "receipts:$on"
            }

            override fun onTypingIndicators(on: Boolean) {
                calls += "typing:$on"
            }

            override fun onNotificationPreviews(on: Boolean) {
                calls += "previews:$on"
            }

            override fun onAppLock(on: Boolean) {
                calls += "applock:$on"
            }

            override fun onBlockScreenshots(on: Boolean) {
                calls += "screenshots:$on"
            }

            override fun onAlwaysRelayCalls(on: Boolean) {
                calls += "relay:$on"
            }

            override fun onRegistrationLock() {
                calls += "registration_lock"
            }

            override fun onUsername() {
                calls += "username"
            }

            override fun onBlockedUsers() {
                calls += "blocked_users"
            }

            override fun onDefaultTimer() {
                calls += "default_timer"
            }

            override fun onBackups() {
                calls += "backups"
            }
        }

    private val sections = listOf("How people reach you", "Messages", "This device", "Account")

    private val rows =
        listOf(
            "Username",
            "Who can see my number",
            "Who can find me by number",
            "Read receipts",
            "Typing indicators",
            "Show message previews in notifications",
            "Default timer for new chats",
            "Blocked users",
            "App lock",
            "Block screenshots",
            "Always relay calls",
            "Registration lock PIN",
            "Linked devices",
            "Secure backups",
        )

    private fun show(
        state: PrivacySettings = PrivacySettings.DEFAULTS,
        extras: PrivacyExtras = PrivacyExtras(),
    ) {
        compose.setContent { MsgrTheme { PrivacyScreen(state = state, extras = extras, actions = actions) } }
    }

    @Test
    fun theTitleSectionsAndEveryRowExistAndEachRowIsAtLeast44dp() {
        show()

        compose.onNode(heading("Privacy")).assertExists()
        compose.onNode(hasContentDescription("Back to chats")).assertHeightIsAtLeast(44.dp)
        sections.forEach { compose.onNode(heading(it)).performScrollTo().assertExists() }
        rows.forEach { label ->
            compose
                .onNode(hasText(label))
                .performScrollTo()
                .assertHeightIsAtLeast(44.dp)
        }
    }

    @Test
    fun theDefaultsRenderAsTheTicketSpecifies() {
        show()

        compose.onNode(hasTestTag(PrivacyTags.USERNAME) and hasText("None")).assertExists()
        compose.onNode(hasTestTag(PrivacyTags.READ_RECEIPTS)).assertIsOn()
        compose.onNode(hasTestTag(PrivacyTags.TYPING_INDICATORS)).assertIsOn()
        compose.onNode(hasTestTag(PrivacyTags.DEFAULT_TIMER) and hasText("Off")).performScrollTo()
        compose.onNode(hasTestTag(PrivacyTags.APP_LOCK)).performScrollTo().assertIsOff()
        compose.onNode(hasTestTag(PrivacyTags.BLOCK_SCREENSHOTS)).performScrollTo().assertIsOff()
        compose.onNode(hasTestTag(PrivacyTags.ALWAYS_RELAY_CALLS)).performScrollTo().assertIsOff()
        compose.onNode(hasTestTag(PrivacyTags.REGISTRATION_LOCK) and hasText("Off")).performScrollTo()
        compose.onNode(hasTestTag(PrivacyTags.LINKED_DEVICES) and hasText("1 of 5")).performScrollTo()
        // The section headers are drawn uppercase but read in sentence case: no node carries the capitals.
        compose.onAllNodes(hasText("HOW PEOPLE REACH YOU")).assertCountEquals(0)
    }

    @Test
    fun switchesReportTheFlippedValueAndChoosersTheChosenOption() {
        show()

        compose.onNode(hasTestTag(PrivacyTags.READ_RECEIPTS)).performClick()
        compose.onNode(hasTestTag(PrivacyTags.APP_LOCK)).performScrollTo().performClick()
        compose.onNode(hasText("Who can see my number")).performClick()
        // The menu item, not the find-by-number row whose value also reads "Everyone".
        val menuItem = hasText("Everyone") and hasClickAction() and !hasText("Who can find me by number")
        compose.onNode(menuItem).performClick()
        compose.onNode(hasContentDescription("Back to chats")).performScrollTo().performClick()
        compose.waitForIdle()

        val expected = listOf("receipts:false", "applock:true", "number:Everyone", "back")
        assertEquals("actions reported: $calls", expected, calls.toList())
    }

    /** MSGR-3.9-ANDROID: the Username row shows the confirmed username and opens the Username screen. */
    @Test
    fun theUsernameRowShowsTheUsernameAndOpensItsScreen() {
        show(extras = PrivacyExtras(username = "rowan.42"))

        compose.onNode(hasTestTag(PrivacyTags.USERNAME) and hasText("rowan.42")).assertHeightIsAtLeast(44.dp)
        compose.onNode(hasTestTag(PrivacyTags.USERNAME)).performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("username"), calls.toList())
    }

    /** MSGR-5.6-ANDROID: "Blocked users" sits under Messages, shows how many are blocked, and opens their list. */
    @Test
    fun theBlockedUsersRowShowsTheCountAndOpensTheList() {
        show(extras = PrivacyExtras(blockedCount = 2))

        compose
            .onNode(hasTestTag(PrivacyTags.BLOCKED_USERS) and hasText("Blocked users") and hasText("2"))
            .performScrollTo()
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("blocked_users"), calls.toList())
    }

    /** MSGR-5.2-ANDROID: the Default timer row shows formatTimer's label and now opens the Timer screen. */
    @Test
    fun theDefaultTimerRowShowsTheTimerAndOpensTheTimerScreen() {
        show(state = PrivacySettings.DEFAULTS.copy(defaultTimerSeconds = 604_800L))

        compose
            .onNode(hasTestTag(PrivacyTags.DEFAULT_TIMER) and hasText("1 week") and hasClickAction())
            .performScrollTo()
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("default_timer"), calls.toList())
    }

    /** MSGR-9.2-ANDROID: Secure backups reads "Off" or "On · last <date>" and opens the Backups screen. */
    @Test
    fun theSecureBackupsRowShowsItsStateAndOpensTheBackupsScreen() {
        show(extras = PrivacyExtras(backupsOn = true, lastBackupLabel = "14 Oct"))

        compose
            .onNode(hasTestTag(PrivacyTags.SECURE_BACKUPS) and hasText("On · last 14 Oct") and hasClickAction())
            .performScrollTo()
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("backups"), calls.toList())
    }

    @Test
    fun theSecureBackupsRowReadsOffWhileBackupsAreOff() {
        show()

        compose.onNode(hasTestTag(PrivacyTags.SECURE_BACKUPS) and hasText("Off")).performScrollTo().assertExists()
    }

    /** MSGR-5.2-ANDROID: until msgr.db's settings have loaded, the Default timer row is disabled like the others. */
    @Test
    fun theDefaultTimerRowIsDisabledUntilTheSettingsLoad() {
        show(extras = PrivacyExtras(ready = false))

        compose.onNode(hasTestTag(PrivacyTags.DEFAULT_TIMER)).performScrollTo().assertIsNotEnabled().performClick()
        compose.waitForIdle()

        assertEquals("actions reported before load: $calls", emptyList<String>(), calls.toList())
    }

    /**
     * MSGR-3.11-ANDROID: the notification-previews switch sits under Messages, reads on by default (the pre-setting
     * behavior), is at least 44dp, and reports the flipped value; off renders off.
     */
    @Test
    fun theNotificationPreviewsSwitchDefaultsOnAndReportsTheFlippedValue() {
        show()

        compose
            .onNode(hasTestTag(PrivacyTags.NOTIFICATION_PREVIEWS) and hasText("Show message previews in notifications"))
            .performScrollTo()
            .assertHeightIsAtLeast(44.dp)
            .assertIsOn()
            .performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("previews:false"), calls.toList())
    }

    @Test
    fun theNotificationPreviewsSwitchRendersOffAndReportsOn() {
        show(state = PrivacySettings.DEFAULTS.copy(notificationPreviews = false))

        compose.onNode(hasTestTag(PrivacyTags.NOTIFICATION_PREVIEWS)).performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("previews:true"), calls.toList())
    }

    /** MSGR-3.11-ANDROID: until msgr.db's settings have loaded, the previews switch is disabled so no tap is lost. */
    @Test
    fun theNotificationPreviewsSwitchIsDisabledUntilTheSettingsLoad() {
        show(extras = PrivacyExtras(ready = false))

        compose
            .onNode(hasTestTag(PrivacyTags.NOTIFICATION_PREVIEWS))
            .performScrollTo()
            .assertIsNotEnabled()
            .performClick()
        compose.waitForIdle()

        assertEquals("actions reported before load: $calls", emptyList<String>(), calls.toList())
    }

    /**
     * MSGR-11.15-ANDROID: the notice is pinned below the scrolling rows, so it is on screen without scrolling. Before
     * the fix it was the last child of the scroll, below every row — off screen on a typical phone-height emulator.
     */
    @Test
    fun theNoticeIsVisibleWithoutScrolling() {
        show(extras = PrivacyExtras(notice = "Set a screen lock in your device settings to use app lock"))

        compose.onNode(hasTestTag(PrivacyTags.NOTICE)).assertIsDisplayed()
    }

    /**
     * MSGR-11.15-ANDROID: while a registration-lock call is in flight, App lock and Registration lock are disabled in
     * semantics (and drawn dimmed), and tapping them reports nothing. Before the fix the Registration lock row simply
     * lost its click action, so it carried no Disabled state.
     */
    @Test
    fun whileBusyAppLockAndRegistrationLockAreDisabled() {
        show(extras = PrivacyExtras(busy = true))

        compose.onNode(hasTestTag(PrivacyTags.APP_LOCK)).performScrollTo().assertIsNotEnabled()
        compose.onNode(hasTestTag(PrivacyTags.REGISTRATION_LOCK)).performScrollTo().assertIsNotEnabled()
        compose.onNode(hasTestTag(PrivacyTags.REGISTRATION_LOCK)).performClick()
        compose.onNode(hasTestTag(PrivacyTags.APP_LOCK)).performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals("actions reported while busy: $calls", emptyList<String>(), calls.toList())
    }

    /** The recording fake above, plus the MSGR-20.4-ANDROID In-app sounds event. */
    private val soundActions =
        object : PrivacyActions by actions {
            override fun onInAppSounds(on: Boolean) {
                calls += "sounds:$on"
            }
        }

    private fun showSounds(
        state: PrivacySettings = PrivacySettings.DEFAULTS,
        extras: PrivacyExtras = PrivacyExtras(),
    ) {
        compose.setContent { MsgrTheme { PrivacyScreen(state = state, extras = extras, actions = soundActions) } }
    }

    /**
     * MSGR-20.4-ANDROID: the In-app sounds switch sits under Messages between Link previews and Default timer, reads
     * on by default, carries its subtitle in the same one switch node, is at least 44dp and reports the flipped value.
     */
    @Test
    fun theInAppSoundsSwitchDefaultsOnWithItsSubtitleAndReportsTheFlippedValue() {
        showSounds()

        val row =
            hasTestTag(PrivacyTags.IN_APP_SOUNDS) and
                hasText("In-app sounds") and
                hasText(
                    "Play a sound for messages you send and receive while the app is open. " +
                        "Notifications keep their sound.",
                )
        compose
            .onNode(row)
            .performScrollTo()
            .assertHeightIsAtLeast(44.dp)
            .assertIsOn()
        val top = { tag: String -> compose.onNode(hasTestTag(tag)).fetchSemanticsNode().boundsInRoot.top }
        val links = top(PrivacyTags.LINK_PREVIEWS)
        val sounds = top(PrivacyTags.IN_APP_SOUNDS)
        val timer = top(PrivacyTags.DEFAULT_TIMER)
        val order = "link previews $links < in-app sounds $sounds < default timer $timer"
        assertTrue(order, links < sounds && sounds < timer)
        compose.onNode(row).performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("sounds:false"), calls.toList())
    }

    @Test
    fun theInAppSoundsSwitchRendersOffAndReportsOn() {
        showSounds(state = PrivacySettings.DEFAULTS.copy(inAppSounds = false))

        compose.onNode(hasTestTag(PrivacyTags.IN_APP_SOUNDS)).performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("sounds:true"), calls.toList())
    }

    /** MSGR-20.4-ANDROID: until msgr.db's settings have loaded, the switch is disabled so no tap is lost. */
    @Test
    fun theInAppSoundsSwitchIsDisabledUntilTheSettingsLoad() {
        showSounds(extras = PrivacyExtras(ready = false))

        compose.onNode(hasTestTag(PrivacyTags.IN_APP_SOUNDS)).performScrollTo().assertIsNotEnabled().performClick()
        compose.waitForIdle()

        assertEquals("actions reported before load: $calls", emptyList<String>(), calls.toList())
    }

    /**
     * MSGR-23.2-ANDROID: the Stories switch sits under Messages after In-app sounds and before Default timer, reads on
     * by default with its subtitle in the one switch node, is at least 44dp, and reports the flipped value both ways.
     */
    @Test
    fun theStoriesSwitchDefaultsOnWithItsSubtitleAndReportsTheFlippedValue() {
        val storyActions =
            object : PrivacyActions by actions {
                override fun onStories(on: Boolean) {
                    calls += "stories:$on"
                }
            }
        var state by mutableStateOf(PrivacySettings.DEFAULTS)
        compose.setContent {
            MsgrTheme { PrivacyScreen(state = state, extras = PrivacyExtras(), actions = storyActions) }
        }

        val row =
            hasTestTag(PrivacyTags.STORIES) and
                hasText("Stories") and
                hasText("Share and view stories. Off hides the Stories tab.")
        compose.onNode(row).performScrollTo().assertHeightIsAtLeast(44.dp).assertIsOn()
        val top = { tag: String -> compose.onNode(hasTestTag(tag)).fetchSemanticsNode().boundsInRoot.top }
        val sounds = top(PrivacyTags.IN_APP_SOUNDS)
        val stories = top(PrivacyTags.STORIES)
        val timer = top(PrivacyTags.DEFAULT_TIMER)
        assertTrue("in-app sounds $sounds < stories $stories < timer $timer", sounds < stories && stories < timer)
        compose.onNode(row).performClick()
        compose.waitForIdle()
        state = PrivacySettings.DEFAULTS.copy(stories = false)
        compose.onNode(row).performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("stories:false", "stories:true"), calls.toList())
    }
}
