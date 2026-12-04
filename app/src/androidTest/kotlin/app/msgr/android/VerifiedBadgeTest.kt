package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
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
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * MSGR-30.2-ANDROID on the stateless screens, in the dark AND the light theme: the Main artboard's verified badge —
 * seal filled with the accent fade, on-accent checkmark, background ring — on a verified one-to-one contact's chat-list
 * avatar, 18dp with its bottom-end 5dp outside the 48dp tile (measured bounds); none on an unverified contact, a group
 * or Note to Self (AC1, AC4); "Verified" in the verified avatar's description only (AC5); and the same badge after the
 * name in the conversation header and on the contact profile, as tall as the name's line (AC3). Every visual case
 * samples the captured pixels against the palette's tokens and saves its PNG via [saveScreenshot].
 */
@RunWith(AndroidJUnit4::class)
class VerifiedBadgeTest {
    @get:Rule
    val compose = createComposeRule()

    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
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

    /** The pixel at artboard units ([u], [v]) of the badge's 24-unit viewBox, in a captured badge [image]. */
    private fun unitPixel(
        image: Bitmap,
        u: Float,
        v: Float,
    ): Pair<Int, Int> = (u / UNITS * image.width).toInt() to (v / UNITS * image.height).toInt()

    /**
     * The badge's four parts in [image]: the fade at a top-start and a bottom-end point of the seal (each equal to the
     * fade there and nearer its own stop), on-accent on the checkmark's stroke, and the ring — background — between
     * the seal's top lobe and the box edge.
     */
    private fun assertBadgePixels(
        what: String,
        image: Bitmap,
        palette: MsgrPalette,
    ) {
        val accent1 = palette.accent1.toArgb()
        val accent2 = palette.accent2.toArgb()
        listOf(Triple("top-start", SEAL_TOP_START, accent1), Triple("bottom-end", SEAL_BOTTOM_END, accent2)).forEach {
            val (side, point, nearer) = it
            val (x, y) = unitPixel(image, point.first, point.second)
            val pixel = image.getPixel(x, y)
            val fade = fadeArgb(palette, image.width, image.height, x, y)
            assertTrue("$what seal $side ($x,$y) ${hex(pixel)} is not the fade ${hex(fade)}", nearColor(pixel, fade))
            val farther = if (nearer == accent1) accent2 else accent1
            assertTrue(
                "$what seal $side ${hex(pixel)} is not nearer ${hex(nearer)} than ${hex(farther)}",
                colorDistance(pixel, nearer) < colorDistance(pixel, farther),
            )
        }
        val (cx, cy) = unitPixel(image, CHECK.first, CHECK.second)
        val onAccent = palette.onAccent.toArgb()
        assertTrue(
            "$what checkmark ($cx,$cy) ${hex(image.getPixel(cx, cy))} is not onAccent ${hex(onAccent)}",
            nearColor(image.getPixel(cx, cy), onAccent),
        )
        val (rx, ry) = unitPixel(image, RING.first, RING.second)
        val background = palette.background.toArgb()
        assertTrue(
            "$what ring ($rx,$ry) ${hex(image.getPixel(rx, ry))} is not the background ${hex(background)}",
            nearColor(image.getPixel(rx, ry), background),
        )
    }

    private fun assertNear(
        what: String,
        expected: Dp,
        actual: Dp,
    ) = assertTrue("$what: expected $expected, measured $actual", abs((expected - actual).value) <= DP_TOLERANCE)

    // AC1, AC4, AC5: the chat list.

    private val verified =
        ConversationRow(id = "mara", peerAci = MARA, title = "Mara Okafor", previewText = "hi", verified = true)
    private val unverified = ConversationRow(id = "dad", peerAci = DAD, title = "Dad", previewText = "hi")

    private fun showList(
        dark: Boolean,
        vararg rows: ConversationRow,
    ) = show(dark) {
        val ui = ChatListUi(rows = rows.toList(), folders = emptyList(), filter = ChatFilter.All, query = "")
        ChatListScreen(ui = ui, actions = noListActions, formatter = ChatTimeFormatter())
    }

    @Test
    fun aVerifiedCellHasTheBadgeAtTheAvatarsBottomEndAndAnUnverifiedOneNoneInBothThemes() {
        listOf(true, false).forEach { dark ->
            val palette = paletteFor(dark)
            showList(dark, verified, unverified)
            saveScreenshot("ac1-verified-cell-${theme(dark)}", unmerged(ChatListTags.row("mara")).captureToImage())
            saveScreenshot("ac1-unverified-cell-${theme(dark)}", unmerged(ChatListTags.row("dad")).captureToImage())

            val avatar = bounds(ChatListTags.avatar("mara"))
            val badge = bounds(ChatListTags.verifiedBadge("mara"))
            assertNear("${theme(dark)} avatar width", AVATAR, avatar.right - avatar.left)
            assertNear("${theme(dark)} badge width", BADGE, badge.right - badge.left)
            assertNear("${theme(dark)} badge height", BADGE, badge.bottom - badge.top)
            assertNear("${theme(dark)} badge end past the avatar's", OVERHANG, badge.right - avatar.right)
            assertNear("${theme(dark)} badge bottom past the avatar's", OVERHANG, badge.bottom - avatar.bottom)
            assertBadgePixels("${theme(dark)} chat list", capture(ChatListTags.verifiedBadge("mara")), palette)

            unmerged(ChatListTags.verifiedBadge("dad")).assertDoesNotExist()
            val tile = palette.surface2.toArgb()
            val plain = capture(ChatListTags.avatar("dad"))
            val (px, py) = tileCorner(plain)
            assertTrue(
                "${theme(dark)} unverified avatar's bottom-end ${hex(plain.getPixel(px, py))} is not the tile",
                sameColor(plain.getPixel(px, py), tile),
            )
            val badged = capture(ChatListTags.avatar("mara"))
            assertTrue(
                "${theme(dark)} verified avatar's bottom-end is still the bare tile",
                !sameColor(badged.getPixel(px, py), tile),
            )
        }
    }

    /** Inside the tile's rounded bottom-end corner, where the badge's seal lies on a verified avatar. */
    private fun tileCorner(image: Bitmap): Pair<Int, Int> {
        val inset = (TILE_CORNER_INSET.value * compose.density.density).toInt()
        return image.width - inset to image.height - inset
    }

    @Test
    fun groupCellsAndNoteToSelfNeverShowTheBadgeEvenWhenFlaggedVerified() {
        val group =
            ConversationRow(id = "tenants", kind = ConversationKind.Group, title = "Tenants Union", verified = true)
        val note = ConversationRow(id = "note", kind = ConversationKind.Self, peerAci = SELF, verified = true)
        listOf(true, false).forEach { dark ->
            showList(dark, group, note)
            saveScreenshot("ac4-group-cell-${theme(dark)}", unmerged(ChatListTags.row("tenants")).captureToImage())
            saveScreenshot("ac4-note-to-self-cell-${theme(dark)}", unmerged(ChatListTags.row("note")).captureToImage())

            listOf("tenants", "note").forEach { id ->
                unmerged(ChatListTags.verifiedBadge(id)).assertDoesNotExist()
                unmerged(ChatListTags.avatar(id)).assert(noDescription)
            }
            val image = capture(ChatListTags.avatar("tenants"))
            val (px, py) = tileCorner(image)
            assertTrue(
                "${theme(dark)} group avatar's bottom-end ${hex(image.getPixel(px, py))} is not the bare tile",
                sameColor(image.getPixel(px, py), paletteFor(dark).surface2.toArgb()),
            )
        }
    }

    private val noDescription = SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription)

    @Test
    fun talkBackReadsVerifiedOnlyOnTheVerifiedContactsAvatar() {
        showList(dark = true, verified, unverified)

        unmerged(ChatListTags.avatar("mara")).assert(hasContentDescription("Verified"))
        unmerged(ChatListTags.avatar("dad")).assert(noDescription)
        // The badge itself is decorative: the avatar says it once.
        unmerged(ChatListTags.verifiedBadge("mara")).assert(noDescription)
    }

    // AC3: the conversation header and the contact profile.

    @Test
    fun theConversationHeaderShowsTheBadgeAfterTheNameAsTallAsItsLineInBothThemes() {
        listOf(true, false).forEach { dark ->
            show(dark) {
                val state = ConversationUiState(title = "Mara Okafor", selfAci = SELF, verified = true)
                ConversationScreen(state, ComposerState(), noConversationActions, ConversationFormat(ZoneOffset.UTC))
            }
            val header = compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).captureToImage()
            saveScreenshot("ac3-conversation-header-${theme(dark)}", header)
            val name = compose.onNode(heading("Mara Okafor"), useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertBadgeAfterName("${theme(dark)} header", name, ConversationTags.VERIFIED_BADGE, HEADER_GAP)
            assertBadgePixels("${theme(dark)} header", capture(ConversationTags.VERIFIED_BADGE), paletteFor(dark))
        }
    }

    @Test
    fun theContactProfileShowsTheBadgeAfterTheNameAsTallAsItsLineInBothThemes() {
        listOf(true, false).forEach { dark ->
            show(dark) {
                ContactProfileScreen(ContactProfileUiState(title = "Mara", verified = true), noProfileActions)
            }
            val profile = compose.onRoot().captureToImage()
            saveScreenshot("ac3-contact-profile-${theme(dark)}", profile)
            val name = bounds(ContactProfileTags.TITLE)
            assertBadgeAfterName("${theme(dark)} profile", name, ContactProfileTags.VERIFIED_CHECK, null)
            assertBadgePixels("${theme(dark)} profile", capture(ContactProfileTags.VERIFIED_CHECK), paletteFor(dark))
        }
    }

    /** The badge at [tag]: square, as tall as the one-line [name], vertically centred on it, just after its end. */
    private fun assertBadgeAfterName(
        what: String,
        name: DpRect,
        tag: String,
        gap: Dp?,
    ) {
        val badge = bounds(tag)
        assertNear("$what badge height vs the name's line", name.bottom - name.top, badge.bottom - badge.top)
        assertNear("$what badge is square", badge.bottom - badge.top, badge.right - badge.left)
        assertNear("$what badge centre vs the name's", (name.top + name.bottom) / 2, (badge.top + badge.bottom) / 2)
        assertTrue("$what badge ($badge) does not start after the name ($name)", badge.left >= name.right - 0.5.dp)
        gap?.let { assertNear("$what gap name → badge", it, badge.left - name.right) }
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
        object : ContactProfileActions {
            override fun onBack() = Unit

            override fun onMessage() = Unit

            override fun onStartCall(video: Boolean) = Unit

            override fun onOpenTimer() = Unit

            override fun onOpenVerify() = Unit

            override fun onToggleMute() = Unit

            override fun onBlock() = Unit

            override fun onUnblock() = Unit
        }

    private companion object {
        const val MARA = "00000000-0000-4000-8000-0000000000b0"
        const val DAD = "00000000-0000-4000-8000-0000000000d0"
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val UNITS = 24f
        const val DP_TOLERANCE = 0.5f
        val AVATAR = 48.dp
        val BADGE = 18.dp
        val OVERHANG = 5.dp
        val HEADER_GAP = 6.dp

        /** 6dp in from the tile's bottom-end: inside its 16dp rounded corner, and inside the badge's seal. */
        val TILE_CORNER_INSET = 6.dp

        /** Artboard units: inside the seal near its top-start and bottom-end, clear of the checkmark. */
        val SEAL_TOP_START = 6f to 6.5f
        val SEAL_BOTTOM_END = 18f to 18f

        /** The middle of the checkmark's first stroke, M7.6 12.3 l3 3. */
        val CHECK = 9.1f to 13.8f

        /** Above the top lobe (whose edge is at y≈1.27 there): inside the 3-unit ring's outer half. */
        val RING = 12f to 0.5f
    }
}
