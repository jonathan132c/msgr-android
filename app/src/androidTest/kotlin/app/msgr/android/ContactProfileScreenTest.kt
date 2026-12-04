package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.GroupComposerMode
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * MSGR-18.1-ANDROID on the stateless screens: the conversation header's avatar and name block open the contact
 * profile in a direct chat and Group info in a group (AC5), and the contact profile's rows and buttons — each at least
 * 48dp, each with an accessibility label, the action buttons equal — report their events; Block asks first.
 */
@RunWith(AndroidJUnit4::class)
class ContactProfileScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = CopyOnWriteArrayList<String>()

    private val actions =
        object : ContactProfileActions {
            override fun onBack() {
                events += "back"
            }

            override fun onMessage() {
                events += "message"
            }

            override fun onStartCall(video: Boolean) {
                events += if (video) "video" else "voice"
            }

            override fun onOpenTimer() {
                events += "timer"
            }

            override fun onOpenVerify() {
                events += "verify"
            }

            override fun onToggleMute() {
                events += "mute"
            }

            override fun onBlock() {
                events += "block"
            }

            override fun onUnblock() {
                events += "unblock"
            }
        }

    private val full =
        ContactProfileUiState(
            title = "Mara Okafor",
            profileName = "Mara Okafor",
            username = "mara.42",
            verified = true,
            timerSeconds = ConversationFixture.WEEK_SECONDS,
        )

    private fun show(state: ContactProfileUiState = full) {
        compose.setContent { MsgrTheme { ContactProfileScreen(state, actions) } }
    }

    private fun hasClickLabel(label: String): SemanticsMatcher = SemanticsMatcher("click label '$label'") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    private fun hasDescription(label: String): SemanticsMatcher = SemanticsMatcher("description '$label'") {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    }

    /** The moved entry point (the regression the ticket names) and AC5's group header, on the stateless screen. */
    @Test
    fun theDirectHeaderOpensTheContactProfileAndAGroupHeaderStillOpensGroupInfo() {
        val opened = CopyOnWriteArrayList<String>()
        val header =
            object : ConversationActions {
                override fun onBack() = Unit

                override fun onComposerChange(text: String) = Unit

                override fun onSend() = Unit

                override fun onReply(message: MessageRow) = Unit

                override fun onCancelReply() = Unit

                override fun onRetry(message: MessageRow) = Unit

                override fun onOpenContactProfile() {
                    opened += "profile"
                }

                override fun onOpenSafetyNumber() {
                    opened += "safety"
                }

                override fun onOpenGroupInfo() {
                    opened += "group"
                }
            }
        val direct = ConversationUiState(title = "Mara Okafor", selfAci = SERVED_ACI)
        var state by mutableStateOf(direct)
        compose.setContent {
            MsgrTheme { ConversationScreen(state, ComposerState(), header, ConversationFormat(ZoneOffset.UTC)) }
        }

        compose
            .onNodeWithTag(ConversationTags.OPEN_PROFILE)
            .assertHeightIsAtLeast(44.dp)
            .assert(hasClickLabel("Contact info"))
            .tapHeaderAvatar()
        compose.waitForIdle()
        assertEquals("direct header taps", listOf("profile"), opened.toList())

        compose.runOnIdle { state = direct.copy(group = GroupConversation(GroupComposerMode.Open, emptyList())) }
        compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).assert(hasClickLabel("Group info")).tapHeaderAvatar()
        compose.waitForIdle()
        assertEquals("header taps after the group", listOf("profile", "group"), opened.toList())
    }

    @Test
    fun everyRowAndButtonIsAtLeast48dpLabelledAndReportsItsEvent() {
        show()

        compose
            .onNodeWithTag(ContactProfileTags.BACK)
            .assertHeightIsAtLeast(48.dp)
            .assert(hasDescription("Back to conversation"))
        listOf(
            ContactProfileTags.MESSAGE to "Message Mara",
            ContactProfileTags.VOICE to "Voice call Mara",
            ContactProfileTags.VIDEO to "Video call Mara",
        ).forEach { (tag, label) ->
            compose.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assert(hasDescription(label)).assertIsEnabled()
        }
        listOf(
            ContactProfileTags.PROFILE_NAME to "Profile name",
            ContactProfileTags.USERNAME to "Username",
            ContactProfileTags.TIMER to "Disappearing messages",
            ContactProfileTags.VERIFY to "Verify safety number",
            ContactProfileTags.MUTE to "Mute notifications",
            ContactProfileTags.BLOCK to "Block Mara",
        ).forEach { (tag, label) ->
            compose
                .onNode(hasTestTag(tag) and hasText(label, substring = true))
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
        }
        compose.onNode(hasTestTag(ContactProfileTags.TIMER) and hasText("1 week", substring = true)).assertExists()
        compose.onNode(hasTestTag(ContactProfileTags.VERIFY) and hasText("Verified", substring = true)).assertExists()
        compose.onNode(hasTestTag(ContactProfileTags.MUTE) and hasText("Off", substring = true)).assertExists()
        compose.onNodeWithTag(ContactProfileTags.VERIFIED_CHECK).assertExists()

        listOf(
            ContactProfileTags.BACK,
            ContactProfileTags.MESSAGE,
            ContactProfileTags.VOICE,
            ContactProfileTags.VIDEO,
            ContactProfileTags.TIMER,
            ContactProfileTags.VERIFY,
            ContactProfileTags.MUTE,
        ).forEach { compose.onNodeWithTag(it).performScrollTo().performClick() }
        compose.waitForIdle()
        assertEquals(
            "events",
            listOf("back", "message", "voice", "video", "timer", "verify", "mute"),
            events.toList(),
        )
    }

    @Test
    fun theThreeActionButtonsAreEqualWidth() {
        show()

        val widths = listOf(ContactProfileTags.MESSAGE, ContactProfileTags.VOICE, ContactProfileTags.VIDEO).map {
            compose.onNodeWithTag(it).getUnclippedBoundsInRoot().width.value
        }
        assertTrue("action widths $widths", widths.all { abs(it - widths.first()) < 1f })
    }

    @Test
    fun unknownProfileNameAndUsernameHideTheirRowsAndAnUnverifiedPeerHasNoCheck() {
        show(ContactProfileUiState(title = "mara.42", timerSeconds = 0, muted = true))

        compose.onNodeWithTag(ContactProfileTags.PROFILE_NAME).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.USERNAME).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.VERIFIED_CHECK).assertDoesNotExist()
        compose.onNode(hasTestTag(ContactProfileTags.VERIFY) and hasText("Not verified", substring = true)).assertExists()
        compose.onNode(hasTestTag(ContactProfileTags.TIMER) and hasText("Off", substring = true)).assertExists()
        compose.onNode(hasTestTag(ContactProfileTags.MUTE) and hasText("On", substring = true)).assertExists()
        // A single-word title is its own first name.
        compose.onNode(hasTestTag(ContactProfileTags.BLOCK) and hasText("Block mara.42")).assertExists()
    }

    @Test
    fun callsAreDisabledUnderTheSamePolicyAsTheHeader() {
        show(full.copy(callsEnabled = false))

        compose.onNodeWithTag(ContactProfileTags.VOICE).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.VIDEO).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.MESSAGE).assertIsEnabled()
    }

    /**
     * MSGR-11.90-ANDROID nit 4: a disabled Voice button's FILL is dimmed, not just its glyph and label. Rendered
     * pixels, like BackupsScreenTest's MSGR-11.30 check. MSGR-27.18-ANDROID: enabled, the call shortcut is the neutral
     * fade (it was the full surface); disabled it stays the flat, dimmed surface.
     */
    @Test
    fun aDisabledVoiceButtonsFillIsDimmedAndTheEnabledOneHasTheNeutralFadeFill() {
        var enabled by mutableStateOf(false)
        compose.setContent { MsgrTheme { ContactProfileScreen(full.copy(callsEnabled = enabled), actions) } }

        val surface = devicePalette().surface.toArgb()
        val voice = compose.onNodeWithTag(ContactProfileTags.VOICE)
        val disabled = voice.assertIsNotEnabled().colors()
        compose.runOnIdle { enabled = true }
        val shown = voice.assertIsEnabled().colors()

        // Counted over the whole capture, not one sample point: the fill is most of the button either way. Disabled,
        // the fill must be the surface at DISABLED_CONTENT_ALPHA over the screen background — not the full surface.
        val dimmed = devicePalette().surface.copy(alpha = DISABLED_CONTENT_ALPHA).compositeOver(devicePalette().background).toArgb()
        val shownShare = shown.neutralFadeShare(devicePalette())
        val dimmedShare = disabled.share(dimmed)
        assertTrue(
            "enabled: only $shownShare of the button is the neutral fade; $shown",
            shownShare > MOSTLY_FILL,
        )
        assertTrue(
            "disabled: only $dimmedShare of the button is the dimmed fill ${hex(dimmed)}; $disabled",
            dimmedShare > MOSTLY_FILL,
        )
        assertTrue("disabled: full-surface pixels left; $disabled", disabled.share(surface) < STRAY_EDGES)
    }

    /** A captured node's pixels, and the share of them that is a colour. */
    private class Capture(val width: Int, val height: Int, val pixels: IntArray) {
        fun share(color: Int): Double = pixels.count { sameColor(it, color) }.toDouble() / pixels.size

        /** The share of pixels that are the neutral fade at their own place (MSGR-27.18-ANDROID). */
        fun neutralFadeShare(palette: MsgrPalette): Double = pixels.indices.count { i ->
            nearColor(pixels[i], neutralFadeArgb(palette, width, height, i % width, i / width))
        }.toDouble() / pixels.size

        /** Size and the three commonest colours, for an assertion message. */
        override fun toString(): String {
            val top = pixels.toList().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3)
            return "${width}x$height px, commonest ${top.joinToString { "${hex(it.key)}=${it.value}" }}"
        }
    }

    /**
     * The node's pixels as the SCREEN shows them: cut from a capture of the root at the node's bounds. A capture of the
     * node itself can record only the node's own graphics layer, which — with alpha after the fill, the very defect
     * under test — leaves the fill out of the image.
     */
    private fun SemanticsNodeInteraction.colors(): Capture {
        val bounds = fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().captureToImage().asAndroidBitmap()
        val left = bounds.left.roundToInt()
        val top = bounds.top.roundToInt()
        val width = bounds.width.roundToInt().coerceAtMost(root.width - left)
        val height = bounds.height.roundToInt().coerceAtMost(root.height - top)
        val pixels = IntArray(width * height)
        root.getPixels(pixels, 0, width, left, top, width, height)
        return Capture(width, height, pixels)
    }

    /**
     * MSGR-11.90-ANDROID nit 2: with no photo the initials are still drawn on the tile, but TalkBack has no node for
     * them — from Back it goes straight to the name heading.
     */
    @Test
    fun withNoPhotoTheInitialsAreDrawnButAreNotAnAccessibilityNode() {
        show(full.copy(avatar = null))

        val initials = ChatListFormat.initials(full.title)
        val onTile = hasAnyAncestor(hasTestTag(ContactProfileTags.AVATAR))
        compose.onAllNodes(onTile and hasText(initials), useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodes(hasText(initials), useUnmergedTree = true).assertCountEquals(0)
        compose.onNode(hasTestTag(ContactProfileTags.TITLE) and hasText(full.title)).assert(isHeading())

        val tile = compose.onNodeWithTag(ContactProfileTags.AVATAR).colors()
        assertTrue("no accent initials drawn on the avatar tile: $tile", tile.share(devicePalette().accent.toArgb()) > 0.0)
    }

    @Test
    fun blockAsksFirstCancelDoesNothingAndUnblockNeedsNoConfirmation() {
        var state by mutableStateOf(full)
        compose.setContent { MsgrTheme { ContactProfileScreen(state, actions) } }

        compose.onNodeWithTag(ContactProfileTags.BLOCK).performScrollTo().performClick()
        compose.onNode(hasText("Block Mara?")).assertExists()
        compose.onNodeWithTag(ContactProfileTags.BLOCK_CANCEL).assertHeightIsAtLeast(48.dp).performClick()
        compose.waitForIdle()
        assertEquals("events after Cancel", emptyList<String>(), events.toList())

        compose.onNodeWithTag(ContactProfileTags.BLOCK).performScrollTo().performClick()
        compose.onNodeWithTag(ContactProfileTags.BLOCK_CONFIRM).assertHeightIsAtLeast(48.dp).performClick()
        compose.waitForIdle()
        assertEquals("events after confirming", listOf("block"), events.toList())

        compose.runOnIdle { state = full.copy(blocked = true) }
        val unblock = hasTestTag(ContactProfileTags.BLOCK) and hasText("Unblock Mara")
        compose.onNode(unblock).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ContactProfileTags.BLOCK_CONFIRM).assertDoesNotExist()
        assertEquals("events after Unblock", listOf("block", "unblock"), events.toList())
    }
}

/** At least this share of an enabled action button's captured pixels is its surface fill (glyph and label aside). */
private const val MOSTLY_FILL = 0.25

/** A dimmed button may still show a few anti-aliased glyph-edge pixels that land on the surface colour; no more. */
private const val STRAY_EDGES = 0.02
