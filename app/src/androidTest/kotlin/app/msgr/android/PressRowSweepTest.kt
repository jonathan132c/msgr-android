package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.contact.ContactProfileActions
import app.msgr.android.ui.contact.ContactProfileScreen
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.contact.ContactProfileUiState
import app.msgr.android.ui.contacts.FindContactsMatch
import app.msgr.android.ui.contacts.FindContactsScreen
import app.msgr.android.ui.contacts.FindContactsTags
import app.msgr.android.ui.contacts.FindContactsUi
import app.msgr.android.ui.conversation.MessageMenu
import app.msgr.android.ui.conversation.MessageMenuState
import app.msgr.android.ui.conversation.Reactions
import app.msgr.android.ui.group.GroupInfoTags
import app.msgr.android.ui.group.MemberRow
import app.msgr.android.ui.nav.MsgrTabBar
import app.msgr.android.ui.nav.TopLevelTab
import app.msgr.android.ui.privacy.ValueRow
import app.msgr.android.ui.stories.StoriesActions
import app.msgr.android.ui.stories.StoriesScreen
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoriesUi
import app.msgr.android.ui.stories.StoryRowUi
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrPressIndication
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.MemberRowState
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/**
 * MSGR-27.5-ANDROID: the shared press on every clickable row and card, pressed and held on a paused clock in both
 * themes. For each site: the theme provides MsgrPressIndication and a null ripple configuration (Material's ripple
 * off); the probe's drawn shape is the site's own bounds grown exactly 1dp per side at settled progress 1; a rendered
 * pixel half a dp OUTSIDE the site turns the press colour (the raised token for a row with no fill, the card's own
 * fill otherwise) where at rest it is not — the visibility proof, since the probe reports what a node drew even when a
 * clip earlier in the chain cut it back; a pixel just inside the edge is exactly the raised token (an unfilled row: no
 * ripple tint over it) or unchanged (a filled card); the site's and its siblings' measured bounds are identical at
 * rest, while held and after release; and release restores the rest pixels.
 *
 * AC1: a chat list row, a settings row and the contact profile's Voice call shortcut card. AC3: a contact row (Find
 * contacts), a group member row, a story row, a menu item (the message menu's Pin row) and a bottom navigation item
 * (its press is Material's 64x32dp indicator pill around the icon, MSGR-27.2). The third test covers the sites this
 * ticket changed — a clip before their clickable hid the growth (red before: the outside pixel stayed the sheet or
 * background colour). AC2 (no animation at an animator duration scale of 0) is PressRowMotionTest.
 */
// ExperimentalMaterial3Api: LocalRippleConfiguration / RippleConfiguration, read to prove Material's ripple is off.
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
class PressRowSweepTest {
    @get:Rule
    val compose = createComposeRule()

    private val recorder = PressRecorder()
    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false
    private var seenIndication: Indication? = null
    private var seenRipple: RippleConfiguration? = RippleConfiguration()

    private fun show(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        recorder.clear()
        compose.runOnIdle {
            sceneDark = dark
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                CompositionLocalProvider(LocalPressProbe provides recorder) {
                    MsgrTheme(dark = sceneDark) {
                        seenIndication = LocalIndication.current
                        seenRipple = LocalRippleConfiguration.current
                        Box(Modifier.fillMaxSize().background(paletteFor(sceneDark).background).padding(INSET.dp)) {
                            scene()
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
    }

    /** What a held site draws outside its bounds: the raised token, a flat fill, or the neutral fade. */
    private enum class Kind { Raised, Solid, Fade }

    /** The edge the outside pixel is read past: the top (rows stacked in a column) or the end (cards side by side). */
    private enum class Edge { Top, End }

    /**
     * One site: [content] composed, [target] pressed and held, [siblings] measured. [pill] for a tab, whose press node
     * is the icon inside the item and whose drawn shape is the indicator pill; [solid] is a [Kind.Solid] site's fill.
     */
    private class Case(
        val name: String,
        val target: () -> SemanticsNodeInteraction,
        val siblings: List<() -> SemanticsNodeInteraction>,
        val kind: Kind = Kind.Raised,
        val edge: Edge = Edge.Top,
        val pill: Boolean = false,
        val solid: (MsgrPalette) -> Int = { it.raised.toArgb() },
        val content: @Composable () -> Unit,
    )

    private fun string(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun string(
        id: Int,
        arg: String,
    ): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, arg)

    private fun tag(tag: String): () -> SemanticsNodeInteraction = {
        compose.onNodeWithTag(tag, useUnmergedTree = true)
    }

    private fun text(text: String): () -> SemanticsNodeInteraction = { compose.onNodeWithText(text) }

    private fun described(text: String): () -> SemanticsNodeInteraction = {
        compose.onNodeWithContentDescription(text)
    }

    /** Three stacked rows tagged by [tagOf]: the middle one ([B]) is pressed, the other two are its siblings. */
    private fun stacked(
        name: String,
        tagOf: (String) -> String,
        content: @Composable () -> Unit,
    ) = Case(name, tag(tagOf(B)), listOf(tag(tagOf(A)), tag(tagOf(C))), content = content)

    private fun ac1Cases(): List<Case> = listOf(
        stacked("chat list row", ChatListTags::row) {
            ChatListScreen(ui = chatList(), actions = NoChatListActions, formatter = ChatTimeFormatter())
        },
        Case("settings row", tag(SETTING_B), listOf(tag(SETTING_A), tag(SETTING_C))) {
            Column {
                listOf(SETTING_A, SETTING_B, SETTING_C).forEach {
                    ValueRow(label = it, value = "Everyone", modifier = Modifier.testTag(it), onClick = {})
                }
            }
        },
        Case(
            "call shortcut card",
            tag(ContactProfileTags.VOICE),
            listOf(tag(ContactProfileTags.MESSAGE), tag(ContactProfileTags.VIDEO)),
            kind = Kind.Fade,
            edge = Edge.End,
        ) {
            ContactProfileScreen(ContactProfileUiState(title = "Mara Okafor"), object : ContactProfileActions {})
        },
    )

    private fun ac3Cases(): List<Case> = listOf(
        stacked("contact row", FindContactsTags::match) {
            val matches = listOf(A, B, C).mapIndexed { i, aci -> FindContactsMatch(aci, NAMES[i], "+1555010000$i") }
            FindContactsScreen(FindContactsUi.Done(matches, complete = true), noActions())
        },
        stacked("member row", GroupInfoTags::member) {
            Column {
                listOf(A, B, C).forEachIndexed { i, aci ->
                    val row = MemberRowState(aci, NAMES[i], "M$i", null, admin = false, self = false, manageable = true)
                    MemberRow(row, noActions())
                }
            }
        },
        stacked("story row", StoriesTags::row) { Stories() },
        Case("menu item", text(string(R.string.conversation_pin)), menuRowSiblings()) { Menu() },
        Case(
            "bottom navigation item",
            text(TopLevelTab.Calls.label),
            listOf(text(TopLevelTab.Chats.label), text(TopLevelTab.Stories.label)),
            pill = true,
        ) {
            MsgrTabBar(currentDestination = null, onSelect = {}, tabs = TopLevelTab.entries)
        },
    )

    /** The sites this ticket changed: a clip before their clickable cut the growth off. */
    private fun clippedCases(): List<Case> = listOf(
        Case("menu item", text(string(R.string.conversation_pin)), menuRowSiblings()) { Menu() },
        Case("More reactions", described(string(R.string.conversation_more_emoji)), listOf(quick(0))) { Menu() },
        Case("reaction button", quick(0), listOf(quick(1))) { Menu() },
        Case(
            "selected reaction button",
            described(string(R.string.conversation_remove_reaction)),
            listOf(quick(0)),
            kind = Kind.Solid,
            solid = { it.surface2.toArgb() },
        ) { Menu(ownReaction = Reactions.QUICK[1]) },
        Case(
            "My story card",
            tag(StoriesTags.MY_STORY),
            listOf(tag(StoriesTags.NEW_TEXT), tag(StoriesTags.row(A))),
            kind = Kind.Fade,
            edge = Edge.End,
        ) { Stories() },
        Case(
            "Stories header button",
            tag(StoriesTags.NEW_TEXT),
            listOf(tag(StoriesTags.NEW_PHOTO)),
            kind = Kind.Fade,
            edge = Edge.End,
        ) { Stories() },
        Case(
            "message-request card",
            tag(ChatListTags.REQUEST_BANNER),
            listOf(tag(ChatListTags.row(A))),
            kind = Kind.Fade,
            edge = Edge.End,
        ) {
            val request = ConversationFixture.conversation(REQUEST).copy(request = true)
            ChatListScreen(ui = chatList(extra = request), actions = NoChatListActions, formatter = ChatTimeFormatter())
        },
    )

    @Test
    fun aChatRowASettingsRowAndACallShortcutCardGrowOneDpWithNoRippleWhileSiblingsStayPut() {
        listOf(true, false).forEach { dark -> ac1Cases().forEach { check(it, dark) } }
    }

    @Test
    fun contactMemberStoryMenuAndTabItemsShowTheSharedPressWithNoRippleWhileSiblingsStayPut() {
        listOf(true, false).forEach { dark -> ac3Cases().forEach { check(it, dark) } }
    }

    @Test
    fun theClippedCardsAndMenuControlsShowTheirGrowthOutsideTheirBounds() {
        // Every site is checked and every failure reported, so a clip left at any of them is named, not just the first.
        val failures = mutableListOf<String?>()
        listOf(true, false).forEach { dark ->
            clippedCases().forEach { case ->
                try {
                    check(case, dark)
                } catch (failure: AssertionError) {
                    failures += failure.message
                    // A check failing while held leaves its press down: lift it (if any) before the next scene.
                    runCatching { case.target().releasePress() }
                    compose.settlePress()
                }
            }
        }
        assertTrue("clipped sites:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    private fun check(
        case: Case,
        dark: Boolean,
    ) {
        val what = "${if (dark) "dark" else "light"} ${case.name}"
        val palette = paletteFor(dark)
        show(dark, case.content)
        assertSame("$what: the theme's indication", MsgrPressIndication, seenIndication)
        assertNull("$what: the theme's ripple configuration (Material's ripple)", seenRipple)
        val node = case.target()
        val bounds = node.boundsPx()
        val siblings = case.siblings.map { it().boundsPx() }
        val rest = compose.rootBitmap()

        node.pressAndHold()
        compose.settlePress()
        val frame = recorder.last(bounds, raised = case.kind == Kind.Raised)
        assertEquals("$what: settled progress", 1f, frame.progress)
        val px = PressGrowth.GROWTH_DP * compose.density.density
        val drawn = frame.drawnInRoot()
        if (case.pill) {
            val density = compose.density.density
            assertEquals("$what: pill width", PILL_WIDTH_DP * density + 2 * px, drawn.width, PRESS_EPS)
            assertEquals("$what: pill height", PILL_HEIGHT_DP * density + 2 * px, drawn.height, PRESS_EPS)
            assertEquals("$what: pill centre x", frame.boundsInRoot.center.x, drawn.center.x, PRESS_EPS)
            assertEquals("$what: pill centre y", frame.boundsInRoot.center.y, drawn.center.y, PRESS_EPS)
        } else {
            assertGrownBy("$what: drawn shape vs the site's bounds", bounds, drawn, px)
        }
        val held = compose.rootBitmap()
        assertEquals("$what: bounds while held", bounds, node.boundsPx())
        assertEquals("$what: sibling bounds while held", siblings, case.siblings.map { it().boundsPx() })

        val (ox, oy) = outsidePoint(case, frame.boundsInRoot, drawn)
        val expected = expected(case, palette, drawn, ox, oy)
        val restOutside = rest.getPixel(ox, oy)
        assertFalse(
            "$what: at rest the pixel outside is ${hex(restOutside)}, already the press colour",
            matches(case, restOutside, expected),
        )
        val heldOutside = held.getPixel(ox, oy)
        assertTrue(
            "$what: held, the pixel half a dp outside is ${hex(heldOutside)}, not the press colour ${hex(expected)} " +
                "(the growth is clipped or not drawn)",
            matches(case, heldOutside, expected),
        )
        if (!case.pill) checkInterior(what, case, palette, frame.boundsInRoot, rest, held)

        node.releasePress()
        compose.settlePress()
        val after = compose.rootBitmap().getPixel(ox, oy)
        assertTrue("$what: after release the outside pixel is ${hex(after)}", sameColor(after, restOutside))
        if (case.kind != Kind.Raised) assertEquals("$what: released progress", 0f, recorder.last(bounds).progress)
        assertEquals("$what: sibling bounds after release", siblings, case.siblings.map { it().boundsPx() })
    }

    /**
     * Just inside the edge: an unfilled row is exactly the raised token while held (a ripple would tint it); a filled
     * card's pixel is unchanged by the press (only the 1dp band past its edge changes).
     */
    // detekt LongParameterList: the case, its palette and bounds, and the two captures being compared.
    @Suppress("LongParameterList")
    private fun checkInterior(
        what: String,
        case: Case,
        palette: MsgrPalette,
        box: Rect,
        rest: Bitmap,
        held: Bitmap,
    ) {
        val inset = INTERIOR_DP * compose.density.density
        val (x, y) =
            when (case.edge) {
                Edge.Top -> box.center.x.toInt() to (box.top + inset).toInt()
                Edge.End -> (box.right - inset).toInt() to box.center.y.toInt()
            }
        val pixel = held.getPixel(x, y)
        val expected = if (case.kind == Kind.Raised) palette.raised.toArgb() else rest.getPixel(x, y)
        assertTrue("$what: inside the edge while held ${hex(pixel)}, not ${hex(expected)}", sameColor(pixel, expected))
    }

    /**
     * Half way between the press node's edge and the drawn shape's — half a dp out for a row or card grown 1dp, inside
     * the pill above a tab's icon — mid-width for [Edge.Top], mid-height for [Edge.End].
     */
    private fun outsidePoint(
        case: Case,
        box: Rect,
        drawn: Rect,
    ): Pair<Int, Int> = when (case.edge) {
        Edge.Top -> box.center.x.toInt() to ((box.top + drawn.top) / 2).toInt()
        Edge.End -> ((box.right + drawn.right) / 2).toInt() to box.center.y.toInt()
    }

    private fun expected(
        case: Case,
        palette: MsgrPalette,
        drawn: Rect,
        x: Int,
        y: Int,
    ): Int = when (case.kind) {
        Kind.Raised -> palette.raised.toArgb()
        Kind.Solid -> case.solid(palette)
        Kind.Fade -> {
            val w = drawn.width.roundToInt()
            val h = drawn.height.roundToInt()
            neutralFadeArgb(palette, w, h, x - drawn.left.roundToInt(), y - drawn.top.roundToInt())
        }
    }

    private fun matches(
        case: Case,
        pixel: Int,
        expected: Int,
    ): Boolean = if (case.kind == Kind.Fade) nearColor(pixel, expected) else sameColor(pixel, expected)

    private fun quick(index: Int) = described(string(R.string.conversation_react_with, Reactions.QUICK[index]))

    /** The menu rows above and below Pin. */
    private fun menuRowSiblings() = listOf(R.string.conversation_reply, R.string.conversation_copy).map {
        text(string(it))
    }

    @Composable
    private fun Menu(ownReaction: String? = null) {
        val message =
            MessageRow(
                id = MESSAGE,
                conversationId = A,
                senderAci = SELF,
                sentAt = ConversationFixture.at(14, 10),
                body = "On my way, see you at the station",
                status = MessageStatus.Read,
            )
        val state = MessageMenuState(message, canEdit = false, pinned = false, ownReaction = ownReaction)
        MessageMenu(state, NoConversationActions)
    }

    @Composable
    private fun Stories() {
        val palette = paletteFor(sceneDark)
        val rows =
            listOf(A, B, C).mapIndexed { i, key ->
                StoryRowUi(key, NAMES[i], "S$i", "2h ago", "View ${NAMES[i]}’s story", palette.raised, palette.text)
            }
        val actions = StoriesActions(onNewTextStory = {}, onNewPhotoStory = {}, onMyStory = {}, onOpen = {})
        StoriesScreen(StoriesUi(selfInitials = "ME", fresh = rows, viewed = emptyList()), actions = actions)
    }

    /** Three chats, newest first, so [B] sits between [A] and [C]; [extra] (a request) adds the request banner. */
    private fun chatList(extra: ConversationRow? = null) = ChatListUi(
        rows =
        listOf(A, B, C).mapIndexed { i, id ->
            val at = ConversationFixture.at(LATEST_HOUR - i, 6)
            ConversationFixture.conversation(id).copy(title = NAMES[i], lastMessageAt = at)
        } + listOfNotNull(extra),
        folders = emptyList(),
        filter = ChatFilter.All,
        query = "",
    )

    private companion object {
        const val INSET = 16
        const val INTERIOR_DP = 1.5f
        const val LATEST_HOUR = 14
        const val PILL_WIDTH_DP = 64f
        const val PILL_HEIGHT_DP = 32f
        const val A = "00000000-0000-4000-8000-0000000000c1"
        const val B = "00000000-0000-4000-8000-0000000000c2"
        const val C = "00000000-0000-4000-8000-0000000000c3"
        const val REQUEST = "request-1"
        const val MESSAGE = "menu-1"
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val SETTING_A = "Read receipts"
        const val SETTING_B = "Typing indicators"
        const val SETTING_C = "Link previews"
        val NAMES = listOf("Amir Haddad", "Mara Okafor", "Lena Vogel")
    }
}
