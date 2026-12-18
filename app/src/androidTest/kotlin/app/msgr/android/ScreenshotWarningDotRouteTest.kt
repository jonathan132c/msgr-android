package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.ScreenshotDotTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-33.6-ANDROID AC4: the chat list, the conversation header, the contact profile and Group info's member list each
 * show the dot for a peer whose stored flag is true — through the production routes over the app's real msgr.db, the
 * flag written through ProfileDao as ProfileSync writes it — and none for a control peer whose flag is false, a group
 * or Note to Self. The dot is found in each surface's own avatar wrapper (its test tag) and measured against that
 * avatar's top-left corner, and it follows the stored flag without the screen reopening. Every wait is on the node it
 * waits for, bounded by ASYNC_TIMEOUT_MS, never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotWarningDotRouteTest {
    private val compose = createEmptyComposeRule()
    private val relay = TlsRegistrationServer(emptyMap())

    // Same order as ContactProfileRouteTest: the database is reset before the credentials are seeded, never after.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay)
            .around(FreshSettingsRule())
            .around(compose)

    /** Mara's flag is stored true, Dad's false; a group and Note to Self (own account flagged) sit beside them. */
    private fun seed() {
        seedConversations(
            ConversationFixture.conversation().copy(expireTimerSeconds = 0),
            ConversationRow(id = "dad", peerAci = DAD_ACI, title = "Dad", previewText = "hi"),
            ConversationRow(id = "tenants", kind = ConversationKind.Group, title = "Tenants Union", previewText = "hi"),
            ConversationRow(id = "note", kind = ConversationKind.Self, peerAci = SERVED_ACI, previewText = "hi"),
        )
        runBlocking {
            val db = MsgrDb.get(targetContext())
            withContext(MsgrDb.dispatcher) {
                db.profiles.setContactProfile(ConversationFixture.MARA_ACI, "Mara Okafor", null, null, 1L, true)
                db.profiles.setContactProfile(DAD_ACI, "Dad", null, null, 1L, false)
                db.profiles.setContactProfile(SERVED_ACI, "Me", null, null, 1L, true)
            }
        }
    }

    private fun setFlag(
        aci: String,
        allowed: Boolean,
    ) = runBlocking {
        val db = MsgrDb.get(targetContext())
        withContext(MsgrDb.dispatcher) { db.profiles.setContactScreenshotsAllowed(aci, allowed) }
    }

    private fun dotIn(avatarTag: String): SemanticsMatcher = hasContentDescription(DESCRIPTION) and
        hasAnyAncestor(hasTestTag(avatarTag))

    private fun nodes(m: SemanticsMatcher) = compose.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes()

    private fun dots(avatarTag: String): Int = nodes(dotIn(avatarTag)).size

    private fun awaitDots(
        avatarTag: String,
        count: Int,
    ) {
        compose.waitUntil(ASYNC_TIMEOUT_MS) { dots(avatarTag) == count }
    }

    /** The dot in [avatarTag] sits on that avatar's own top-left corner, a quarter of its edge plus the ring. */
    private fun assertTopLeft(avatarTag: String) {
        val avatar = compose.onNode(hasTestTag(avatarTag), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val dot =
            compose.onNode(hasTestTag(ScreenshotDotTags.DOT) and hasAnyAncestor(hasTestTag(avatarTag)), true)
                .getUnclippedBoundsInRoot()
        val edge = avatar.right - avatar.left
        val expected = maxOf(8.dp, edge * 0.25f) + 4.dp
        val near = { a: Float, b: Float -> abs(a - b) <= DP_TOLERANCE }
        assertTrue("$avatarTag dot left ${dot.left} vs avatar ${avatar.left}", near(dot.left.value, avatar.left.value))
        assertTrue("$avatarTag dot top ${dot.top} vs avatar ${avatar.top}", near(dot.top.value, avatar.top.value))
        val width = dot.right - dot.left
        assertTrue("$avatarTag dot edge $width vs $expected", near(width.value, expected.value))
    }

    /** AC4 (a), (b), (c): the real chat list, then Mara's conversation header, then her contact profile. */
    @Test
    fun theChatListTheConversationHeaderAndTheContactProfileShowTheDotForAPeerWhoseFlagIsTrue() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))

            awaitDots(ChatListTags.avatar("mara"), 1)
            assertTopLeft(ChatListTags.avatar("mara"))
            // The control peer, the group and Note to Self (flagged, but never a person's dot) show none. The avatar
            // wrapper is a descendant of the row's clickable, which merges it away: it exists only in the unmerged tree.
            listOf("dad", "tenants", "note").forEach { id ->
                compose.awaitUnmerged(hasTestTag(ChatListTags.avatar(id)))
                assertEquals("dots on $id's avatar", 0, dots(ChatListTags.avatar(id)))
            }

            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            awaitDots(ConversationTags.HEADER_AVATAR, 1)
            assertTopLeft(ConversationTags.HEADER_AVATAR)

            compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
            compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
            awaitDots(ContactProfileTags.AVATAR, 1)
            assertTopLeft(ContactProfileTags.AVATAR)
        }
    }

    /** AC4 (e): a peer whose flag is false shows none in the header. */
    @Test
    fun aControlPeerWhoseFlagIsFalseShowsNoDotInTheHeader() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("dad"))
            compose.onNode(chatRow("dad")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            compose.awaitUnmerged(hasTestTag(ConversationTags.HEADER_AVATAR))

            assertEquals("dots in Dad's header", 0, dots(ConversationTags.HEADER_AVATAR))
        }
    }

    /** AC3's "without reopening the screen": the stored flag changing adds and removes the dot on the open list. */
    @Test
    fun theDotFollowsTheStoredFlagOnAnOpenChatList() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            awaitDots(ChatListTags.avatar("mara"), 1)

            setFlag(ConversationFixture.MARA_ACI, false)
            awaitDots(ChatListTags.avatar("mara"), 0)

            setFlag(ConversationFixture.MARA_ACI, true)
            awaitDots(ChatListTags.avatar("mara"), 1)
        }
    }

    private companion object {
        const val DESCRIPTION = "Allows screenshots"
        const val DAD_ACI = "00000000-0000-4000-8000-0000000000d0"
        const val DP_TOLERANCE = 0.5f
    }
}
