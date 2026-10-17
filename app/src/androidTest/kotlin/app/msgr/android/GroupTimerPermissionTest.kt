package app.msgr.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.TimerActions
import app.msgr.android.ui.conversation.TimerTags
import app.msgr.android.ui.group.GroupTimerContent
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.groups.GroupRole
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The screen actually used by GroupTimerRoute respects editInfo even when entered from the conversation header. */
@RunWith(AndroidJUnit4::class)
class GroupTimerPermissionTest {
    @get:Rule
    val compose = createComposeRule()

    private var picks = 0
    private val actions = object : TimerActions {
        override fun onBack() = Unit

        override fun onSelect(seconds: Int) {
            picks++
        }
    }

    @Test
    fun regularMemberCannotChooseAnAdminsOnlyTimer() {
        show(GroupRole.Member)
        compose.onNodeWithTag(TimerTags.option(0)).assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(0, picks) }
    }

    @Test
    fun adminCanChooseAnAdminsOnlyTimer() {
        show(GroupRole.Admin)
        compose.onNodeWithTag(TimerTags.option(0)).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, picks) }
    }

    private fun show(role: GroupRole) {
        val record = GroupFixture.record(role, GroupFixture.adminsOnly())
        compose.setContent {
            MsgrTheme { GroupTimerContent(record, GroupFixture.SELF, record.state?.timerSeconds, actions) }
        }
    }
}
