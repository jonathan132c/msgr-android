package app.msgr.android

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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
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
import app.msgr.android.ui.group.AddMembersTags
import app.msgr.android.ui.group.CreateGroupActions
import app.msgr.android.ui.group.CreateGroupScreen
import app.msgr.android.ui.group.CreateGroupTags
import app.msgr.android.ui.group.CreateGroupUi
import app.msgr.android.ui.group.GroupCandidate
import app.msgr.android.ui.profile.ProfileActions
import app.msgr.android.ui.profile.ProfileScreen
import app.msgr.android.ui.profile.ProfileTags
import app.msgr.android.ui.profile.ProfileUiState
import app.msgr.android.ui.stories.StoriesActions
import app.msgr.android.ui.stories.StoriesScreen
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoriesUi
import app.msgr.android.ui.stories.StoryRowUi
import app.msgr.android.ui.theme.LocalScreenshotWarnings
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.GroupComposerMode
import app.msgr.core.groups.MemberRowState
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-33.6-ANDROID AC3 on the stateless screens, in the dark AND the light theme: a person avatar whose stored flag is
 * true (its account is in [LocalScreenshotWarnings], which MsgrNavHost provides from msgr.db) has a node described
 * "Allows screenshots" at its top-left; every other case — false, absent and unreadable all being "not in the set" — has
 * none, and neither does a group avatar or Note to Self, even when their ids are in the set. Measured geometry (the
 * fill flush with the tile's corner, 25 % of it and at least 8dp, a 2dp ring), captured pixels (flat warn fill, the
 * background ring painted under it), RTL, and an unchanged layout are pinned on the chat list; the other surfaces get
 * the same geometry where a tile is tagged and presence where it is not.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotWarningDotTest {
    @get:Rule
    val compose = createComposeRule()

    private var sceneDark by mutableStateOf(true)
    private var flagged by mutableStateOf(emptySet<String>())
    private var rtl by mutableStateOf(false)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false

    /** One setContent per test (the rule allows no second); later scenes swap the state it reads. */
    private fun show(
        dark: Boolean,
        flags: Set<String>,
        rightToLeft: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        compose.runOnIdle {
            sceneDark = dark
            flagged = flags
            rtl = rightToLeft
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                MsgrTheme(dark = sceneDark) {
                    val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                    CompositionLocalProvider(
                        LocalScreenshotWarnings provides flagged,
                        LocalLayoutDirection provides direction,
                    ) {
                        Box(Modifier.fillMaxSize().background(paletteFor(sceneDark).background)) { scene() }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun theme(dark: Boolean) = if (dark) "dark" else "light"

    private val mara = ConversationRow(id = "mara", peerAci = MARA, title = "Mara Okafor", previewText = "hi")
    private val dad = ConversationRow(id = "dad", peerAci = DAD, title = "Dad", previewText = "hi")

    private fun showList(
        dark: Boolean,
        flags: Set<String>,
        vararg rows: ConversationRow,
        rightToLeft: Boolean = false,
    ) = show(dark, flags, rightToLeft) {
        val ui = ChatListUi(rows = rows.toList(), folders = emptyList(), filter = ChatFilter.All, query = "")
        ChatListScreen(ui = ui, actions = noListActions, formatter = ChatTimeFormatter())
    }

    /** The dot's centre is the warn fill, flat; 1dp outside the fill is the background ring painted over the tile. */
    private fun assertDotPixels(
        what: String,
        tag: String,
        palette: MsgrPalette,
    ) {
        val image = compose.dotNode(tag).captureToImage().asAndroidBitmap()
        val perDp = compose.density.density
        val (cx, cy) = image.width / 2 to image.height / 2
        val warn = palette.warn.toArgb()
        val fill = image.getPixel(cx, cy)
        assertTrue("$what fill centre ${hex(fill)} is not warn ${hex(warn)}", nearColor(fill, warn))
        val aside = image.getPixel(cx + (FLAT_PROBE_DP * perDp).toInt(), cy)
        assertTrue("$what fill 4dp aside ${hex(aside)} is not the flat warn ${hex(warn)}", nearColor(aside, warn))
        // A 12dp fill has a 6dp radius inside its 8dp ring: 7dp from the centre is the ring, over the tile's corner.
        val ring = image.getPixel(cx + (RING_PROBE_DP * perDp).toInt(), cy)
        val background = palette.background.toArgb()
        assertTrue("$what ring ${hex(ring)} is not the background ${hex(background)}", nearColor(ring, background))
        assertFalse("$what ring is still the tile ${hex(ring)}", sameColor(ring, palette.surface2.toArgb()))
    }

    @Test
    fun aFlaggedPersonOnTheChatListHasTheDotAtTheAvatarsTopLeftInBothThemes() {
        listOf(true, false).forEach { dark ->
            showList(dark, setOf(MARA), mara, dad)
            saveScreenshot("ac3-flagged-cell-${theme(dark)}", unmerged(ChatListTags.row("mara")).captureToImage())
            saveScreenshot("ac3-unflagged-cell-${theme(dark)}", unmerged(ChatListTags.row("dad")).captureToImage())

            val dotTag = ChatListTags.screenshotDot("mara")
            val dot = compose.assertDotAtTopLeft("${theme(dark)} chat list", dotTag, ChatListTags.avatar("mara"))
            assertDotNear("${theme(dark)} outer box on the 48dp tile (12dp fill + ring)", 16.dp, dot.right - dot.left)
            assertDotPixels("${theme(dark)} chat list", dotTag, paletteFor(dark))
            assertFalse("${theme(dark)} the dot of an unflagged person", compose.dotExists(ChatListTags.screenshotDot("dad")))
        }
    }

    @Test
    fun theDotIsLiterallyTopLeftEvenWhenTheLayoutIsMirrored() {
        showList(dark = true, setOf(MARA), mara, rightToLeft = true)

        compose.assertDotAtTopLeft("RTL chat list", ChatListTags.screenshotDot("mara"), ChatListTags.avatar("mara"))
    }

    @Test
    fun theDotChangesNeitherTheTileNorTheTitleNorTheRow() {
        showList(dark = true, emptySet(), mara)
        val tags = listOf(ChatListTags.row("mara"), ChatListTags.avatar("mara"))
        val title = { compose.onNode(hasText("Mara Okafor"), useUnmergedTree = true).getUnclippedBoundsInRoot() }
        val before = tags.map(compose::unmergedBounds) + title()
        assertFalse("a dot before the flag was set", compose.dotExists(ChatListTags.screenshotDot("mara")))

        compose.runOnIdle { flagged = setOf(MARA) }
        compose.waitForIdle()

        assertTrue("the dot did not appear", compose.dotExists(ChatListTags.screenshotDot("mara")))
        assertEquals("row, tile and title bounds with the dot", before, tags.map(compose::unmergedBounds) + title())
    }

    @Test
    fun aGroupAvatarAndNoteToSelfNeverHaveTheDotEvenWithTheirIdsInTheSet() {
        // The group row carries a flagged person's id on purpose, and Note to Self's peer is this account's own aci.
        val group = ConversationRow(id = "tenants", kind = ConversationKind.Group, peerAci = MARA, title = "Tenants Union")
        val note = ConversationRow(id = "note", kind = ConversationKind.Self, peerAci = SELF, title = "Note to Self")
        listOf(true, false).forEach { dark ->
            showList(dark, setOf(MARA, SELF, DAD), group, note)

            listOf("tenants", "note").forEach { id ->
                assertFalse("${theme(dark)} $id shows the dot", compose.dotExists(ChatListTags.screenshotDot(id)))
            }
            listOf("tenants", "note").forEach { id -> unmerged(ChatListTags.avatar(id)).assertExists() }
        }
    }

    @Test
    fun theConversationHeaderTileHasTheDotForADirectPeerOnly() {
        listOf(true, false).forEach { dark ->
            show(dark, setOf(MARA)) { Conversation(peerAci = MARA) }
            compose.assertDotAtTopLeft("${theme(dark)} header", ConversationTags.HEADER_SCREENSHOT_DOT, ConversationTags.HEADER_AVATAR)

            show(dark, setOf(MARA, SELF)) { Conversation(peerAci = null) }
            assertFalse("${theme(dark)} group or Note to Self header", compose.dotExists(ConversationTags.HEADER_SCREENSHOT_DOT))
        }
    }

    @Test
    fun theContactProfileAvatarHasTheDot() {
        listOf(true, false).forEach { dark ->
            show(dark, setOf(MARA)) {
                ContactProfileScreen(ContactProfileUiState(title = "Mara Okafor", peerAci = MARA), object : ContactProfileActions {})
            }

            compose.assertDotAtTopLeft("${theme(dark)} contact profile", ContactProfileTags.SCREENSHOT_DOT, ContactProfileTags.AVATAR)
        }
    }

    @Test
    fun theOwnProfilePhotoHasTheDotOnlyForTheOwnAciInTheSet() {
        show(dark = true, setOf(SELF)) { ProfileScreen(ProfileUiState("Rowan", "", ownAci = SELF), noProfileActions) }
        compose.assertDotAtTopLeft("own profile", ProfileTags.SCREENSHOT_DOT, ProfileTags.AVATAR)

        show(dark = true, setOf(MARA)) { ProfileScreen(ProfileUiState("Rowan", "", ownAci = SELF), noProfileActions) }
        assertFalse("own profile with the own aci out of the set", compose.dotExists(ProfileTags.SCREENSHOT_DOT))
    }

    @Test
    fun theAddMembersPickerTilesTheNewGroupCandidatesAndTheMentionPickerTilesHaveTheDot() {
        show(dark = true, setOf(AddMembersFixture.MARA)) { AddMembersFixture.Content(AddMembersFixture.Calls()) }
        assertTrue("Add members: Mara", compose.dotExists(AddMembersTags.screenshotDot(AddMembersFixture.MARA)))
        assertFalse("Add members: Dad", compose.dotExists(AddMembersTags.screenshotDot(AddMembersFixture.DAD)))

        show(dark = true, setOf(MARA)) {
            val ui = CreateGroupUi(listOf(GroupCandidate(MARA, "Mara Okafor"), GroupCandidate(DAD, "Dad")), emptySet(), "")
            CreateGroupScreen(ui, noCreateActions)
        }
        assertTrue("New group: Mara", compose.dotExists(CreateGroupTags.candidateScreenshotDot(MARA)))
        assertFalse("New group: Dad", compose.dotExists(CreateGroupTags.candidateScreenshotDot(DAD)))

        val members =
            listOf(MARA, DAD).mapIndexed { n, aci ->
                MemberRowState(aci, "Member $n", "M$n", null, admin = false, self = false, manageable = false)
            }
        show(dark = true, setOf(MARA)) {
            val state = ConversationUiState("Tenants Union", SELF, group = GroupConversation(GroupComposerMode.Open, members))
            ConversationScreen(state, ComposerState(text = "@"), noConversationActions, ConversationFormat(ZoneOffset.UTC))
        }
        assertTrue("@ picker: Mara", compose.dotExists(ConversationTags.mentionScreenshotDot(MARA)))
        assertFalse("@ picker: Dad", compose.dotExists(ConversationTags.mentionScreenshotDot(DAD)))
    }

    @Test
    fun aPersonsStoryRowHasTheDotAndAGroupsStoryRowNever() {
        val person = story(MARA, "Mara Okafor", personAci = MARA)
        val group = story("tenants-group-id", "Tenants Union", personAci = null)
        show(dark = true, setOf(MARA, "tenants-group-id")) {
            StoriesScreen(ui = StoriesUi("RO", fresh = listOf(person, group), viewed = emptyList()), actions = StoriesActions())
        }

        assertTrue("person story row", compose.dotExists(StoriesTags.screenshotDot(MARA)))
        assertFalse("group story row", compose.dotExists(StoriesTags.screenshotDot("tenants-group-id")))
    }

    private fun story(
        key: String,
        title: String,
        personAci: String?,
    ) = StoryRowUi(key, title, "XX", "1 update", "View $title's story", Color.DarkGray, Color.White, personAci)

    @Composable
    private fun Conversation(peerAci: String?) {
        val state = ConversationUiState(title = "Mara Okafor", selfAci = SELF, peerAci = peerAci)
        ConversationScreen(state, ComposerState(), noConversationActions, ConversationFormat(ZoneOffset.UTC))
    }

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

    private val noProfileActions =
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

    private fun unmerged(tag: String) = compose.onNode(hasTestTag(tag), useUnmergedTree = true)

    private companion object {
        const val MARA = "00000000-0000-4000-8000-0000000000b0"
        const val DAD = "00000000-0000-4000-8000-0000000000d0"
        const val SELF = "00000000-0000-4000-8000-0000000000a1"

        /** Inside the 6dp-radius fill of the 12dp dot, off its centre: flat colour, so still exactly warn. */
        const val FLAT_PROBE_DP = 4

        /** 1dp outside the 6dp-radius fill: in the 2dp ring. */
        const val RING_PROBE_DP = 7
    }
}
