package app.msgr.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.contact.ContactProfileActions
import app.msgr.android.ui.contact.ContactProfileScreen
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.contact.ContactProfileUiState
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-33.9-ANDROID: the 1:1 "Require screenshot blocking" switch on a contact's profile — the ticket's exact words,
 * the row measured below "Disappearing messages" and above "Verify safety number", at least 48dp tall, and a tap
 * emitting the one action with the opposite of the value shown.
 */
@RunWith(AndroidJUnit4::class)
class ContactProfileScreenshotSwitchTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = CopyOnWriteArrayList<String>()

    private val actions =
        object : ContactProfileActions {
            override fun onToggleScreenshots(required: Boolean) {
                events += "screenshots:$required"
            }
        }

    private fun show(required: Boolean) {
        compose.setContent {
            MsgrTheme {
                val state = ContactProfileUiState(title = "Mara Okafor", screenshotsRequired = required)
                ContactProfileScreen(state, actions)
            }
        }
    }

    @Test
    fun theRowReadsAsTheTicketWordsItAndSitsBetweenTheTimerAndVerifyRows() {
        show(required = false)

        compose.onNodeWithText("Require screenshot blocking").assertIsDisplayed()
        val caption =
            "People whose device allows screenshots can't open this chat until they turn on Block screenshots."
        compose.onNodeWithText(caption).assertIsDisplayed()
        val timer = compose.onNodeWithTag(ContactProfileTags.TIMER).getUnclippedBoundsInRoot()
        val row = compose.onNodeWithTag(ContactProfileTags.SCREENSHOTS).getUnclippedBoundsInRoot()
        val verify = compose.onNodeWithTag(ContactProfileTags.VERIFY).getUnclippedBoundsInRoot()
        assertTrue("row top ${row.top} is above the timer's end ${timer.bottom}", row.top >= timer.bottom - TOLERANCE)
        assertTrue("row bottom ${row.bottom} is below Verify's top ${verify.top}", row.bottom <= verify.top + TOLERANCE)
        compose.onNodeWithTag(ContactProfileTags.SCREENSHOTS).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun aTapEmitsTheOppositeOfTheValueShown() {
        show(required = false)
        compose.onNodeWithTag(ContactProfileTags.SCREENSHOTS).performClick()
        compose.waitForIdle()
        assertEquals("from off", listOf("screenshots:true"), events.toList())
    }

    @Test
    fun aTapOnAnOnSwitchTurnsItOff() {
        show(required = true)
        compose.onNodeWithTag(ContactProfileTags.SCREENSHOTS).performClick()
        compose.waitForIdle()
        assertEquals("from on", listOf("screenshots:false"), events.toList())
    }

    private companion object {
        val TOLERANCE = 0.5.dp
    }
}
