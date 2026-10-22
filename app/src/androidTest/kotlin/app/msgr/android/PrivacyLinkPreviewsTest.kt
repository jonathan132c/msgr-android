package app.msgr.android

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** MSGR-5.12-ANDROID: Privacy's "Link previews" switch shows link_previews and reports a flip. */
@RunWith(AndroidJUnit4::class)
class PrivacyLinkPreviewsTest {
    @get:Rule
    val compose = createComposeRule()

    private val flips = mutableListOf<Boolean>()

    private val actions =
        object : PrivacyActions {
            override fun onBack() = Unit

            override fun onNumberVisibility(value: NumberVisibility) = Unit

            override fun onFindByNumber(value: FindByNumber) = Unit

            override fun onReadReceipts(on: Boolean) = Unit

            override fun onTypingIndicators(on: Boolean) = Unit

            override fun onNotificationPreviews(on: Boolean) = Unit

            override fun onAppLock(on: Boolean) = Unit

            override fun onBlockScreenshots(on: Boolean) = Unit

            override fun onAlwaysRelayCalls(on: Boolean) = Unit

            override fun onRegistrationLock() = Unit

            override fun onUsername() = Unit

            override fun onLinkPreviews(on: Boolean) {
                flips += on
            }
        }

    private fun show(settings: PrivacySettings) {
        compose.setContent { MsgrTheme { PrivacyScreen(settings, PrivacyExtras(), actions) } }
    }

    @Test
    fun linkPreviewsIsOnByDefaultAndTurningItOffIsReported() {
        show(PrivacySettings.DEFAULTS)

        compose.onNodeWithTag(PrivacyTags.LINK_PREVIEWS).performScrollTo().assertIsOn().performClick()

        assertEquals("flips", listOf(false), flips)
    }

    @Test
    fun linkPreviewsOffShowsOffAndTurningItOnIsReported() {
        show(PrivacySettings.DEFAULTS.copy(linkPreviews = false))

        compose.onNodeWithTag(PrivacyTags.LINK_PREVIEWS).performScrollTo().assertIsOff().performClick()

        assertEquals("flips", listOf(true), flips)
    }
}
