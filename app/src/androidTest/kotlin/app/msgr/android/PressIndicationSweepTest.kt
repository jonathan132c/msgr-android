package app.msgr.android

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.backups.SecondaryButton
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.FolderChip
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageItem
import app.msgr.android.ui.conversation.TimerOptionRow
import app.msgr.android.ui.group.AddMembersTags
import app.msgr.android.ui.group.PersonRow
import app.msgr.android.ui.privacy.SwitchRow
import app.msgr.android.ui.registration.RegistrationButton
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPressIndication
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.AddMembersLine
import app.msgr.core.groups.AddMembersRow
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-27.2-ANDROID AC3: every listed component and button, pressed and held on a paused clock in both themes. Each
 * press is drawn by the shared press nodes — a probe frame grown exactly 1dp per side at settled progress 1, and back
 * to 0 on release — and no ripple shows: the theme provides MsgrPressIndication and a null ripple configuration (red
 * before the change: Material's RippleNodeFactory), and a filled component's interior pixel is unchanged by the press,
 * since the growth only reaches past its edges. The spring's spec is PressGrowthTest's; its overshoot is observed by
 * PressIndicationTest.
 *
 * Size, padding and touch target ([Measured]: layout bounds, the padding around the element's text, every inner node's
 * bounds, and the clickable node's touch bounds, which must reach the platform's 48dp on both axes) are identical at
 * rest and while held, and identical to before this change. "Before" is measured here, not cited: each case is first
 * composed under the fork point's theme locals (Material's ripple() as LocalIndication and a default
 * RippleConfiguration — what MaterialTheme gave MsgrTheme's content before) and must measure the same as under this
 * change's theme; and [thePressModifiersAddNoLayoutOrTouchArea] shows the site edit this change made — a fill's
 * `background(fill, shape)` became `pressFill(fill, shape)`, and unfilled Material buttons gained `pressRaised()` — adds
 * no layout or touch area (the diff changes no size, padding or minimum-size modifier).
 *
 * Not pressed here: the story composer's Post button, which does not exist on Android yet (MSGR-23.8-ANDROID).
 */
// ExperimentalMaterial3Api: LocalRippleConfiguration / RippleConfiguration, read to prove Material's ripple is off.
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
class PressIndicationSweepTest {
    @get:Rule
    val compose = createComposeRule()

    private val recorder = PressRecorder()
    private var sceneDark by mutableStateOf(true)
    private var sceneFork by mutableStateOf(false)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false
    private var seenIndication: Indication? = null
    private var seenRipple: RippleConfiguration? = RippleConfiguration()

    /** Composes [content]; [fork] puts it under the fork point's theme locals (Material's ripple, its configuration). */
    private fun show(
        dark: Boolean,
        fork: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        recorder.clear()
        compose.runOnIdle {
            sceneDark = dark
            sceneFork = fork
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
                            if (sceneFork) {
                                CompositionLocalProvider(
                                    LocalIndication provides ripple(),
                                    LocalRippleConfiguration provides RippleConfiguration(),
                                ) { scene() }
                            } else {
                                scene()
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
    }

    /**
     * One listed component: [content] composed, [pressTag] pressed and held, the shared fill expected inside [fillTag]'s
     * bounds ([raised] for an unfilled control); [pixel] when the fill has a node of its own to sample (a decoration in a
     * pressed row sits under the row's raised fill).
     */
    private class Case(
        val name: String,
        val pressTag: String,
        val fillTag: String = pressTag,
        val raised: Boolean = false,
        val pixel: Boolean = !raised,
        val content: @Composable () -> Unit,
    )

    private fun cases(): List<Case> = listOf(
        Case("primary button", PRIMARY) { PrimaryButton("Turn on backups", true, {}, PRIMARY) },
        Case("secondary button", SECONDARY) {
            SecondaryButton("Print or write down", onClick = {}, modifier = Modifier.testTag(SECONDARY))
        },
        Case("Material accent button", MATERIAL) {
            Box(Modifier.testTag(MATERIAL)) { RegistrationButton("Next", enabled = true, onClick = {}) }
        },
        Case("unread badge", ChatListTags.row(CHAT), ChatListTags.unreadBadge(CHAT)) {
            ChatListScreen(ui = chatListUi(), actions = NoChatListActions, formatter = ChatTimeFormatter())
        },
        Case("sent bubble", ConversationTags.bubble(BUBBLE)) {
            val row = sent()
            val state = ConversationUiState(title = "Mara", selfAci = SELF, messages = listOf(row))
            MessageItem(row, state, format, NoConversationActions)
        },
        Case("switch on", SWITCH, pixel = false) {
            SwitchRow("Read receipts", checked = true, onCheckedChange = {}, modifier = Modifier.testTag(SWITCH))
        },
        Case("checked checkbox", AddMembersTags.row(MEMBER), pixel = false) { PersonRow(member(), onToggle = {}) },
        Case("selected radio", RADIO, pixel = false) {
            TimerOptionRow("1 hour", selected = true, onClick = {}, modifier = Modifier.testTag(RADIO))
        },
        Case("selected folder chip", CHIP) { FolderChip("Work", selected = true, onClick = {}, tag = CHIP) },
        Case("icon button", ICON, raised = true) { Box(Modifier.size(MinTouchTarget).clickable {}.testTag(ICON)) },
        Case("text button", GHOST, raised = true) {
            // Built as every TextButton site is (MSGR-27.2-ANDROID): Material's own ripple off, the raised press on.
            TextButton(onClick = {}, modifier = Modifier.pressRaised().testTag(GHOST)) {
                Text("Cancel")
            }
        },
    )

    @Test
    fun everyListedComponentUsesTheSharedIndicationAndNoRipple() {
        listOf(true, false).forEach { dark ->
            cases().forEach { case -> check(case, dark) }
        }
    }

    private fun check(
        case: Case,
        dark: Boolean,
    ) {
        val what = "${if (dark) "dark" else "light"} ${case.name}"
        val target = compose.onNodeWithTag(case.pressTag, useUnmergedTree = true)
        show(dark, fork = true, case.content)
        val before = target.measure()
        show(dark, fork = false, case.content)
        assertSame("$what: the theme's indication", MsgrPressIndication, seenIndication)
        assertNull("$what: the theme's ripple configuration", seenRipple)
        val fillNode = compose.onNodeWithTag(case.fillTag, useUnmergedTree = true)
        val rest = target.measure()
        assertEquals("$what: size, padding and touch target vs before this change", before, rest)
        assertTouchTarget(what, rest)
        val restFill = fillNode.boundsPx()
        val restPixel = if (case.pixel) fillNode.fillPixel() else 0

        target.pressAndHold()
        compose.settlePress()
        val frame = recorder.last(restFill, raised = case.raised)
        val px = PressGrowth.GROWTH_DP * compose.density.density
        assertEquals("$what: settled progress", 1f, frame.progress)
        assertGrownBy("$what: drawn shape", ownBox(frame.boundsInRoot), frame.drawn, px)
        assertEquals("$what: size, padding and touch target while held", rest, target.measure())
        assertEquals("$what: fill bounds while held", restFill, fillNode.boundsPx())
        if (case.pixel) {
            val held = fillNode.fillPixel()
            assertTrue("$what: interior ${hex(held)} changed from ${hex(restPixel)} (a ripple?)", sameColor(held, restPixel))
        }
        target.releasePress()
        compose.settlePress()
        if (case.raised) {
            // A raised fill draws nothing once back at 0, so rest is read from the pixels: the background again.
            val after = fillNode.fillPixel()
            val background = paletteFor(dark).background.toArgb()
            assertTrue("$what: after release ${hex(after)} is not the background", sameColor(after, background))
        } else {
            assertEquals("$what: released progress", 0f, recorder.last(restFill, raised = false).progress)
        }
    }

    /** The clickable's touch bounds reach the platform's 48dp minimum touch target on both axes. */
    private fun assertTouchTarget(
        what: String,
        measured: Measured,
    ) {
        val floor = TOUCH_TARGET_DP * compose.density.density
        val touch = measured.touch
        assertTrue("$what: touch height ${touch.height}px under 48dp", touch.height >= floor - 1f)
        assertTrue("$what: touch width ${touch.width}px under 48dp", touch.width >= floor - 1f)
    }

    /**
     * The site edit, fork point vs this change, on an element laid out below the 48dp target (so any touch area the
     * press added would show): a filled button's `background(fill, shape)` vs `pressFill(fill, shape)`, and a TextButton
     * without vs with `pressRaised()` — identical layout bounds, padding, inner nodes and touch bounds.
     */
    @Test
    fun thePressModifiersAddNoLayoutOrTouchArea() {
        val shape = RoundedCornerShape(MsgrDimens.primaryButtonCorner)
        val filled: @Composable (Modifier) -> Unit = { site ->
            Box(Modifier.heightIn(min = BELOW_TARGET.dp).then(site).clickable {}.testTag(NEUTRAL).padding(12.dp)) {
                Text("Send")
            }
        }
        listOf(true, false).forEach { dark ->
            val fill = SolidColor(paletteFor(dark).raised)
            val pairs: List<Triple<String, @Composable () -> Unit, @Composable () -> Unit>> = listOf(
                Triple(
                    "filled button",
                    { filled(Modifier.background(fill, shape)) },
                    { filled(Modifier.pressFill(fill, shape)) },
                ),
                Triple(
                    "text button",
                    { TextButton(onClick = {}, modifier = Modifier.testTag(NEUTRAL)) { Text("Cancel") } },
                    { TextButton(onClick = {}, modifier = Modifier.pressRaised().testTag(NEUTRAL)) { Text("Cancel") } },
                ),
            )
            pairs.forEach { (name, forkSite, changeSite) ->
                val what = "${if (dark) "dark" else "light"} $name"
                val node = compose.onNodeWithTag(NEUTRAL, useUnmergedTree = true)
                show(dark, fork = true, forkSite)
                val before = node.measure()
                show(dark, fork = false, changeSite)
                val after = node.measure()
                assertEquals("$what: size, padding and touch target, fork point vs this change", before, after)
                assertTouchTarget(what, after)
            }
        }
    }

    /**
     * A clickable nested in a press surface (a received bubble's photo, GIF or note): a surface drawn at rest but
     * disabled (`pressFill(..., enabled = false)`, a received bubble) never grows, so the nested clickable draws its own
     * raised press; an enabled one owns the press, so the nested clickable draws nothing and the surface grows.
     */
    @Test
    fun aClickableOnADisabledSurfaceDrawsItsOwnPress() {
        val shape = RoundedCornerShape(MsgrDimens.primaryButtonCorner)
        listOf(false, true).forEach { enabled ->
            val what = if (enabled) "enabled surface" else "disabled surface"
            show(dark = true) {
                val fill = SolidColor(paletteFor(true).surface2)
                Box(Modifier.size(SURFACE_DP.dp).pressFill(fill, shape, enabled = enabled).testTag(SURFACE)) {
                    Box(Modifier.padding(INSET.dp).size(NESTED_W.dp, NESTED_H.dp).clickable {}.testTag(NESTED))
                }
            }
            val nested = compose.onNodeWithTag(NESTED, useUnmergedTree = true)
            val nestedBounds = nested.boundsPx()
            val surfaceBounds = compose.onNodeWithTag(SURFACE, useUnmergedTree = true).boundsPx()
            nested.pressAndHold()
            compose.settlePress()
            val surface = recorder.last(surfaceBounds, raised = false)
            val raised = recorder.inside(nestedBounds, raised = true)
            if (enabled) {
                assertEquals("$what: the surface's held progress", 1f, surface.progress)
                assertTrue("$what: the nested clickable drew its own press: $raised", raised.none { it.progress > 0f })
            } else {
                assertEquals("$what: the surface grew", 0f, surface.progress)
                val own = raised.lastOrNull()
                assertEquals("$what: the nested clickable's held raised press ($own)", 1f, own?.progress)
                val px = PressGrowth.GROWTH_DP * compose.density.density
                assertGrownBy("$what: the nested raised shape", ownBox(own!!.boundsInRoot), own.drawn, px)
            }
            nested.releasePress()
            compose.settlePress()
        }
    }

    private val format = ConversationFormat(ZoneOffset.UTC)

    private fun sent(): MessageRow = MessageRow(
        id = BUBBLE,
        conversationId = CHAT,
        senderAci = SELF,
        sentAt = ConversationFixture.at(14, 10),
        body = "On my way, see you at the station",
        status = MessageStatus.Read,
    )

    private fun chatListUi() = ChatListUi(
        rows = listOf(ConversationFixture.conversation(CHAT).copy(unreadCount = 2)),
        folders = emptyList(),
        filter = ChatFilter.All,
        query = "",
    )

    private fun member(): AddMembersRow {
        val line = AddMembersLine.InYourContacts
        return AddMembersRow(MEMBER, "Amir Haddad", "AH", line, checked = true, enabled = true)
    }

    private companion object {
        const val INSET = 24
        const val TOUCH_TARGET_DP = 48f
        const val BELOW_TARGET = 40
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val PRIMARY = "sweep.primary"
        const val SECONDARY = "sweep.secondary"
        const val MATERIAL = "sweep.material"
        const val SWITCH = "sweep.switch"
        const val RADIO = "sweep.radio"
        const val CHIP = "sweep.chip"
        const val ICON = "sweep.icon"
        const val GHOST = "sweep.ghost"
        const val NEUTRAL = "sweep.neutral"
        const val SURFACE = "sweep.surface"
        const val NESTED = "sweep.nested"
        const val SURFACE_DP = 160
        const val NESTED_W = 112
        const val NESTED_H = 64
        const val CHAT = "mara"
        const val BUBBLE = "sweep-bubble"
        const val MEMBER = "member-amir"
    }
}
