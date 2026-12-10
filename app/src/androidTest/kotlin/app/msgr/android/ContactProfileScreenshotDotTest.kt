package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.conversation.ConversationTags
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-33.6-ANDROID AC4, the contact profile, through the production wiring: MainActivity over msgr.db, from Mara's
 * conversation header into her contact profile, where ContactProfileRoute passes the direct peer's ACI to the shared
 * avatar frame. The flag is written through the production ProfileDao while the profile is open: the dot appears at the
 * avatar's top-left and goes again without reopening the screen. (The a11y-order regressions with the flag false stay
 * ContactProfileScreenTest's and ContactProfileRouteTest's.)
 */
@RunWith(AndroidJUnit4::class)
class ContactProfileScreenshotDotTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private fun flag(allowed: Boolean?) = onMsgrDb { it.profiles.setContactScreenshotsAllowed(ConversationFixture.MARA_ACI, allowed) }

    @Test
    fun theContactProfileAvatarGetsTheDotWhenThePeersFlagTurnsTrueAndLosesItAgain() {
        seedConversations(ConversationFixture.conversation())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
            compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
            assertFalse("a profile dot before any flag", compose.dotExists(ContactProfileTags.SCREENSHOT_DOT))

            flag(true)
            compose.awaitDot(ContactProfileTags.SCREENSHOT_DOT)
            compose.assertDotAtTopLeft("contact profile", ContactProfileTags.SCREENSHOT_DOT, ContactProfileTags.AVATAR)

            flag(false)
            compose.awaitNoDot(ContactProfileTags.SCREENSHOT_DOT)
        }
    }
}
