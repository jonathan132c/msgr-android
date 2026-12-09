package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.group.GroupInfoTags
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStateCipher
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-33.6-ANDROID AC4, Group info's member list, through the production wiring: MainActivity over msgr.db with a held
 * group (this account as admin, Priya as a member), from the group's chat into Group info. The member's flag is written
 * through the production ProfileDao while the list is open: Priya's tile gets the dot at its top-left and loses it again
 * (false, then a cleared flag), and the group's own header tile never has one.
 */
@RunWith(AndroidJUnit4::class)
class GroupInfoScreenshotDotTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val group =
        GroupRecord(
            id = GroupFixture.GROUP_ID,
            revision = 12,
            members = listOf(GroupMember(SERVED_ACI, GroupRole.Admin), GroupMember(PRIYA, GroupRole.Member)),
            state = GroupState("Tenants Union", ""),
            key = ByteArray(GroupStateCipher.KEY_BYTES),
        )

    private fun flagPriya(allowed: Boolean?) = onMsgrDb { it.profiles.setContactScreenshotsAllowed(PRIYA, allowed) }

    @Test
    fun aFlaggedMembersTileGetsTheDotAtItsTopLeftAndTheGroupHeaderTileNeverDoes() {
        val now = System.currentTimeMillis()
        onMsgrDb {
            it.groups.putGroup(group)
            it.groups.groupConversation(group.id, "Tenants Union", 0, now)
        }
        val dot = GroupInfoTags.memberScreenshotDot(PRIYA)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow(group.id))
            flagPriya(true)
            compose.onNode(chatRow(group.id)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            assertFalse("the group's own header tile shows the dot", compose.dotExists(ConversationTags.HEADER_SCREENSHOT_DOT))

            // The avatar end of the header's block opens Group info; its centre is the timer subtitle's link.
            compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
            // Group info is a LazyColumn: the member rows are below the fold and not composed until scrolled to.
            compose.awaitNode(hasTestTag(GroupInfoTags.ROOT))
            compose.onNodeWithTag(GroupInfoTags.ROOT).performScrollToNode(hasTestTag(GroupInfoTags.member(PRIYA)))
            compose.awaitDot(dot)
            compose.assertDotAtTopLeft("group info member", dot, GroupInfoTags.memberAvatar(PRIYA))

            flagPriya(false)
            compose.awaitNoDot(dot)
            flagPriya(true)
            compose.awaitDot(dot)
            flagPriya(null)
            compose.awaitNoDot(dot)
        }
    }

    private companion object {
        const val PRIYA = "01000000-0000-4000-8000-000000000001"
    }
}
