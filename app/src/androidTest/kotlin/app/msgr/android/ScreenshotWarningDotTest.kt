package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.contact.ContactProfileActions
import app.msgr.android.ui.contact.ContactProfileScreen
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.contact.ContactProfileUiState
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.GroupConversation
import app.msgr.android.ui.group.CreateGroupActions
import app.msgr.android.ui.group.CreateGroupScreen
import app.msgr.android.ui.group.CreateGroupTags
import app.msgr.android.ui.group.CreateGroupUi
import app.msgr.android.ui.group.GroupCandidate
import app.msgr.android.ui.group.GroupInfoActions
import app.msgr.android.ui.group.GroupInfoScreen
import app.msgr.android.ui.group.GroupInfoTags
import app.msgr.android.ui.profile.ProfileActions
import app.msgr.android.ui.profile.ProfileScreen
import app.msgr.android.ui.profile.ProfileTags
import app.msgr.android.ui.profile.ProfileUiState
import app.msgr.android.ui.stories.StoriesScreen
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoriesUi
import app.msgr.android.ui.stories.StoryRowUi
import app.msgr.android.ui.theme.LocalScreenshotFlags
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.ScreenshotDotTags
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.GroupComposerMode
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.PermissionLevel
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * MSGR-33.6-ANDROID AC3 on the stateless screens, in the dark AND the light theme: a person avatar whose stored flag is
 * true carries a node "Allows screenshots" at its top-left corner — measured against the avatar's own bounds and
 * pixels, not just present — and one whose flag is false, absent or unread, a group's, or Note to Self's carries
 * none; the dot changes no layout and follows the flag live. Every other surface that draws a person tile gets the
 * same dot from the shared PersonAvatar (AC4's routes over msgr.db are in [ScreenshotWarningDotRouteTest]).
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotWarningDotTest {
    @get:Rule
    val compose = createComposeRule()

    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})

    /** The chat list's gated set: row ids, as ChatListUi.screenshotsAllowed holds them (never peer acis). */
    private var allowed by mutableStateOf(emptySet<String>())
    private var started = false

    /** One setContent per test (the rule allows no second); later scenes swap the state it reads. */
    private fun show(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.runOnIdle {
            sceneDark = dark
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                MsgrTheme(dark = sceneDark) {
                    Box(Modifier.fillMaxSize().background(paletteFor(sceneDark).background)) { scene() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun theme(dark: Boolean) = if (dark) "dark" else "light"

    private fun unmerged(tag: String) = compose.onNode(hasTestTag(tag), useUnmergedTree = true)

    private fun bounds(tag: String): DpRect = unmerged(tag).getUnclippedBoundsInRoot()

    private fun capture(tag: String): Bitmap = unmerged(tag).captureToImage().asAndroidBitmap()

    /** The dot node (by its description) inside the avatar wrapper tagged [avatarTag]. */
    private fun dotIn(avatarTag: String): SemanticsMatcher = hasContentDescription(DESCRIPTION) and
        hasAnyAncestor(hasTestTag(avatarTag))

    private fun dotCount(): Int = compose.onAllNodes(hasContentDescription(DESCRIPTION), true).fetchSemanticsNodes()
        .size

    private fun assertNear(
        what: String,
        expected: Dp,
        actual: Dp,
    ) = assertTrue("$what: expected $expected, measured $actual", abs((expected - actual).value) <= DP_TOLERANCE)

    private val mara = ConversationRow(id = "mara", peerAci = MARA, title = "Mara Okafor", previewText = "hi")
    private val dad = ConversationRow(id = "dad", peerAci = DAD, title = "Dad", previewText = "hi")

    private fun showList(
        dark: Boolean,
        vararg rows: ConversationRow,
    ) = show(dark) {
        val ui =
            ChatListUi(
                rows = rows.toList(),
                folders = emptyList(),
                filter = ChatFilter.All,
                query = "",
                screenshotsAllowed = allowed,
            )
        ChatListScreen(ui = ui, actions = noListActions, formatter = ChatTimeFormatter())
    }

    /**
     * The dot's measured placement and pixels against its avatar [avatarTag]: top-left corner on the avatar's own
     * corner, centre in its top-left quadrant, a 12dp flat warn dot inside a 2dp background ring.
     */
    private fun assertDot(
        what: String,
        avatarTag: String,
        avatarEdge: Dp,
        palette: MsgrPalette,
    ) {
        val avatar = bounds(avatarTag)
        val dot = unmerged(ScreenshotDotTags.DOT).getUnclippedBoundsInRoot()
        assertNear("$what dot left vs the avatar's", avatar.left, dot.left)
        assertNear("$what dot top vs the avatar's", avatar.top, dot.top)
        val edge = maxOf(8.dp, avatarEdge * 0.25f) + 4.dp
        assertNear("$what dot width (dot plus its ring)", edge, dot.right - dot.left)
        assertNear("$what dot height (dot plus its ring)", edge, dot.bottom - dot.top)
        val centreX = (dot.left + dot.right) / 2
        val centreY = (dot.top + dot.bottom) / 2
        val inQuadrant = centreX < (avatar.left + avatar.right) / 2 && centreY < (avatar.top + avatar.bottom) / 2
        assertTrue("$what dot centre ($centreX, $centreY) is not in the avatar's top-left quadrant", inQuadrant)

        val image = capture(ScreenshotDotTags.DOT)
        val warn = palette.warn.toArgb()
        val centre = image.getPixel(image.width / 2, image.height / 2)
        assertTrue("$what dot centre ${hex(centre)} is not the warn colour ${hex(warn)}", sameColor(centre, warn))
        val ringX = (RING_SAMPLE.value * compose.density.density).toInt()
        val ring = image.getPixel(ringX, image.height / 2)
        val background = palette.background.toArgb()
        assertTrue("$what ring ${hex(ring)} is not the background ${hex(background)}", sameColor(ring, background))
    }

    // AC3: the chat list's person avatar.

    @Test
    fun aPersonWhoseFlagIsTrueHasTheDotAtTheAvatarsTopLeftAndNobodyElseDoesInBothThemes() {
        listOf(true, false).forEach { dark ->
            allowed = setOf(mara.id)
            showList(dark, mara, dad)

            assertEquals("${theme(dark)} dots on the screen", 1, dotCount())
            compose.onNode(dotIn(ChatListTags.avatar("mara")), useUnmergedTree = true).assertExists()
            compose.onNode(dotIn(ChatListTags.avatar("dad")), useUnmergedTree = true).assertDoesNotExist()
            assertDot(theme(dark), ChatListTags.avatar("mara"), AVATAR, paletteFor(dark))
            saveScreenshot("ac3-dot-chat-row-${theme(dark)}", unmerged(ChatListTags.row("mara")).captureToImage())
        }
    }

    @Test
    fun aFalseAbsentOrUnreadFlagShowsNoDot() {
        listOf(emptySet(), setOf("someone-else-entirely")).forEach { flags ->
            allowed = flags
            showList(dark = true, mara, dad)

            assertEquals("dots with the allowed set $flags", 0, dotCount())
        }
    }

    @Test
    fun theDotFollowsTheStoredFlagLiveAndChangesNoLayout() {
        allowed = emptySet()
        showList(dark = true, mara, dad)
        val row = bounds(ChatListTags.row("mara"))
        val avatar = bounds(ChatListTags.avatar("mara"))
        assertEquals("dots before the flag arrives", 0, dotCount())

        compose.runOnIdle { allowed = setOf(mara.id) }
        compose.waitForIdle()
        assertEquals("dots once the flag is stored true", 1, dotCount())
        assertEquals("row bounds with the dot", row, bounds(ChatListTags.row("mara")))
        assertEquals("avatar bounds with the dot", avatar, bounds(ChatListTags.avatar("mara")))

        compose.runOnIdle { allowed = emptySet() }
        compose.waitForIdle()
        assertEquals("dots after the flag is cleared", 0, dotCount())
        assertEquals("row bounds without the dot again", row, bounds(ChatListTags.row("mara")))
    }

    // AC3's "never on a group": a group's avatar is passed false by every surface; the conversation header shows both.

    @Test
    fun theConversationHeaderShowsTheDotForAPersonAndNoneForAGroup() {
        show(dark = true) {
            val state = ConversationUiState(title = "Mara Okafor", selfAci = SELF, peerScreenshotsAllowed = true)
            ConversationScreen(state, ComposerState(), noConversationActions, ConversationFormat(ZoneOffset.UTC))
        }
        assertEquals("dots in a person's header", 1, dotCount())
        compose.onNode(dotIn(ConversationTags.HEADER_AVATAR), useUnmergedTree = true).assertExists()
        assertDot("header", ConversationTags.HEADER_AVATAR, HEADER_AVATAR, paletteFor(true))

        show(dark = true) {
            val group = GroupConversation(GroupComposerMode.Open, emptyList())
            val state = ConversationUiState(title = "Tenants Union", selfAci = SELF, group = group)
            ConversationScreen(state, ComposerState(), noConversationActions, ConversationFormat(ZoneOffset.UTC))
        }
        assertEquals("dots in a group's header", 0, dotCount())
    }

    @Test
    fun theContactProfileShowsTheDotEvenThoughItsInitialsAreDecorative() {
        listOf(true, false).forEach { dark ->
            show(dark) {
                ContactProfileScreen(ContactProfileUiState(title = "Mara", screenshotsAllowed = true), noProfileActions)
            }

            assertEquals("${theme(dark)} dots on the contact profile", 1, dotCount())
            compose.onNode(dotIn(ContactProfileTags.AVATAR), useUnmergedTree = true).assertExists()
            compose.onNode(hasText("M"), useUnmergedTree = true).assertDoesNotExist()
            assertDot("${theme(dark)} contact profile", ContactProfileTags.AVATAR, CONTACT_AVATAR, paletteFor(dark))
        }
        show(dark = true) { ContactProfileScreen(ContactProfileUiState(title = "Mara"), noProfileActions) }
        assertEquals("dots with no flag", 0, dotCount())
    }

    // The other surfaces that draw a person tile.

    /** AC4 (d): Group info's member list marks a member whose flag is true, never this account's row or the group. */
    @Test
    fun theGroupMemberListShowsTheDotForAMemberWhoseFlagIsTrue() {
        show(dark = true) {
            GroupInfoScreen(
                state = GroupFixture.state(),
                inviteUrl = null,
                actions = noGroupActions,
                screenshotsAllowed = setOf(GroupFixture.INES, GroupFixture.SELF),
            )
        }
        val ines = hasTestTag(GroupInfoTags.member(GroupFixture.INES))
        compose.onNodeWithTag(GroupInfoTags.ROOT).performScrollToNode(ines)
        compose.waitForIdle()

        assertEquals("dots on the group info screen", 1, dotCount())
        compose.onNode(dotIn(GroupInfoTags.memberAvatar(GroupFixture.INES)), useUnmergedTree = true).assertExists()
        compose.onNode(dotIn(GroupInfoTags.memberAvatar(GroupFixture.SELF)), true).assertDoesNotExist()
        assertDot("group member", GroupInfoTags.memberAvatar(GroupFixture.INES), MEMBER_AVATAR, paletteFor(true))
    }

    @Test
    fun theOwnProfileAvatarShowsTheDotWhenThePrimaryAllowsScreenshots() {
        show(dark = true) { ProfileScreen(ProfileUiState("Ada Lovelace", "", screenshotsAllowed = true), noOwnActions) }
        assertEquals("dots on the own profile", 1, dotCount())
        compose.onNode(dotIn(ProfileTags.AVATAR), useUnmergedTree = true).assertExists()

        show(dark = true) { ProfileScreen(ProfileUiState("Ada Lovelace", ""), noOwnActions) }
        assertEquals("dots on the own profile without the flag", 0, dotCount())
    }

    @Test
    fun theNewGroupPickerMarksOnlyThePeopleWhoseFlagIsTrue() {
        show(dark = true) {
            val candidates = listOf(GroupCandidate(MARA, "Mara Okafor"), GroupCandidate(DAD, "Dad"))
            val ui = CreateGroupUi(candidates, emptySet(), "")
            CompositionLocalProvider(LocalScreenshotFlags provides setOf(MARA)) {
                CreateGroupScreen(ui, noCreateActions)
            }
        }

        assertEquals("dots in the picker", 1, dotCount())
        compose.onNode(dotIn(CreateGroupTags.candidate(MARA)), useUnmergedTree = true).assertExists()
    }

    @Test
    fun aStoriesRowOfAPersonShowsTheDotAndAGroupStoryNeverDoes() {
        show(dark = true) {
            val person = storyRow(MARA, "Mara Okafor", screenshotsAllowed = true)
            val group = storyRow("tenants", "Tenants Union", screenshotsAllowed = false)
            StoriesScreen(ui = StoriesUi("AL", fresh = listOf(person, group), viewed = emptyList()))
        }

        assertEquals("dots on the stories list", 1, dotCount())
        compose.onNode(dotIn(StoriesTags.row(MARA)), useUnmergedTree = true).assertExists()
        compose.onNode(dotIn(StoriesTags.row("tenants")), useUnmergedTree = true).assertDoesNotExist()
    }

    private fun storyRow(
        key: String,
        title: String,
        screenshotsAllowed: Boolean,
    ) = StoryRowUi(
        key = key,
        title = title,
        initials = "MO",
        meta = "1 update · 5 min ago",
        label = "View $title’s story",
        tint = Color.Gray,
        ink = Color.White,
        screenshotsAllowed = screenshotsAllowed,
    )

    private val noRowActions =
        object : ChatRowActions {
            override fun open(row: ConversationRow) = Unit

            override fun setPinned(
                row: ConversationRow,
                pinned: Boolean,
            ) = Unit

            override fun setMuted(
                row: ConversationRow,
                muted: Boolean,
            ) = Unit

            override fun markRead(row: ConversationRow) = Unit

            override fun moveToFolder(
                row: ConversationRow,
                folder: String?,
            ) = Unit

            override fun delete(row: ConversationRow) = Unit
        }

    private val noListActions =
        object : ChatListActions {
            override val row: ChatRowActions = noRowActions

            override fun onQueryChange(query: String) = Unit

            override fun onFilterSelect(filter: ChatFilter) = Unit

            override fun onOpenRequests() = Unit

            override fun onCamera() = Unit

            override fun onMoreOptions() = Unit

            override fun onEditFolders() = Unit
        }

    private val noConversationActions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private val noGroupActions =
        object : GroupInfoActions {
            override fun onBack() = Unit

            override fun onEdit() = Unit

            override fun onMentions() = Unit

            override fun onSearch() = Unit

            override fun onPermission(
                permission: GroupPermission,
                level: PermissionLevel,
            ) = Unit

            override fun onApproval(on: Boolean) = Unit

            override fun onCreateLink() = Unit

            override fun onShareLink() = Unit

            override fun onCopyLink() = Unit

            override fun onTimer() = Unit

            override fun onAddMembers() = Unit

            override fun onMakeAdmin(aci: String) = Unit

            override fun onRemove(aci: String) = Unit

            override fun onApprove(aci: String) = Unit

            override fun onReject(aci: String) = Unit

            override fun onLeave() = Unit
        }

    private val noProfileActions =
        object : ContactProfileActions {
            override fun onBack() = Unit
        }

    private val noOwnActions =
        object : ProfileActions {
            override fun onBack() = Unit

            override fun onName(value: String) = Unit

            override fun onAbout(value: String) = Unit

            override fun onChoosePhoto() = Unit

            override fun onRemovePhoto() = Unit

            override fun onSave() = Unit
        }

    private val noCreateActions =
        object : CreateGroupActions {
            override fun onBack() = Unit

            override fun onNameChange(name: String) = Unit

            override fun onToggle(aci: String) = Unit

            override fun onCreate() = Unit
        }

    private companion object {
        const val DESCRIPTION = "Allows screenshots"
        const val MARA = "00000000-0000-4000-8000-0000000000b0"
        const val DAD = "00000000-0000-4000-8000-0000000000d0"
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val DP_TOLERANCE = 0.5f
        val AVATAR = 48.dp
        val HEADER_AVATAR = 40.dp
        val CONTACT_AVATAR = 96.dp
        val MEMBER_AVATAR = MsgrDimens.memberAvatarSize

        /** A pixel inside the 2dp ring of a 16dp dot and well outside its 12dp warn disc. */
        val RING_SAMPLE = 1.dp
    }
}
