package app.msgr.android

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.TimeLabelAccessibilityView
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * MSGR-34.1-ANDROID over the production [ConversationScreen]: the space between consecutive rows follows the time
 * between them (default under 20 minutes, 12 dp up to 2 hours, then 20 dp with a day-and-time label), measured from
 * the laid-out bounds of the message and label nodes — never from a node merely being present — on the phone and at
 * tablet width, and the label is centred, muted 12 sp at weight 600, and the AccessibilityNodeInfo TalkBack reads for
 * it carries the text as its content description and "Separator" as its role description. The rule itself is pinned exhaustively on the JVM (TimeGapsTest, DayTimeLabelFormatterTest).
 */
@RunWith(AndroidJUnit4::class)
class ConversationTimeGapsTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val format = ConversationFormat(ZoneOffset.UTC)
    private val clock = ConversationFixture.at(15, 0)
    private var expectedMuted = Color.Unspecified
    private var root: View? = null
    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private fun row(
        id: String,
        outgoing: Boolean,
        sentAt: Long,
    ) = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = if (outgoing) self else ConversationFixture.MARA_ACI,
        sentAt = sentAt,
        body = "Message $id",
        status = if (outgoing) MessageStatus.Delivered else null,
    )

    /** m0 10:00, m1 +1 min, m2 +25 min after m1, m3 +3 h after m2 (13:26). */
    private val rows =
        listOf(
            row("m0", outgoing = false, sentAt = ConversationFixture.at(10, 0)),
            row("m1", outgoing = true, sentAt = ConversationFixture.at(10, 1)),
            row("m2", outgoing = false, sentAt = ConversationFixture.at(10, 26)),
            row("m3", outgoing = true, sentAt = ConversationFixture.at(13, 26)),
        )

    private fun show(
        olderMessagesMayExist: Boolean = false,
        tablet: Boolean = false,
    ) {
        compose.setContent {
            MsgrTheme {
                expectedMuted = MsgrColors.muted
                root = LocalView.current
                val state =
                    ConversationUiState(
                        title = "Mara Okafor",
                        selfAci = self,
                        messages = rows,
                        olderMessagesMayExist = olderMessagesMayExist,
                        clock = { clock },
                    )
                if (tablet) {
                    // The same single-pane screen laid out at the tablet artboard's 1180 x 820 dp.
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(Modifier.requiredSize(TABLET_WIDTH.dp, TABLET_HEIGHT.dp)) { Screen(state) }
                    }
                } else {
                    Screen(state)
                }
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun Screen(state: ConversationUiState) {
        ConversationScreen(state, ComposerState(), actions, format)
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun bounds(tag: String): Rect = node(tag).fetchSemanticsNode().boundsInRoot

    private fun dp(px: Float): Float = px / compose.density.density

    private fun message(id: String): Rect = bounds(ConversationTags.message(id))

    private fun label(id: String): Rect = bounds(ConversationTags.timeLabel(id))

    private fun assertDp(
        what: String,
        expected: Float,
        actualPx: Float,
    ) {
        val actual = dp(actualPx)
        assertTrue("$what: expected $expected dp, measured $actual dp", abs(actual - expected) <= TOLERANCE_DP)
    }

    private fun assertGaps() {
        val m0 = message("m0")
        val m1 = message("m1")
        val m2 = message("m2")
        val m3 = message("m3")
        val l3 = label("m3")
        val default = MsgrDimens.messageGap.value
        // (a) 1 minute apart: the list's own spacing, exactly what it was before this change.
        assertDp("1-minute gap (m1.top - m0.bottom)", default, m1.top - m0.bottom)
        assertEquals(10f, default, 0f)
        // (b) 25 minutes apart.
        assertDp("25-minute gap (m2.top - m1.bottom)", 12f, m2.top - m1.bottom)
        // (c) 3 hours apart: the label sits 20 dp under m2 and above m3.
        assertDp("3-hour gap (label.top - m2.bottom)", 20f, l3.top - m2.bottom)
        assertTrue("label ${dp(l3.bottom)} must end above m3 ${dp(m3.top)}", l3.bottom <= m3.top)
        // (f) label to message.
        assertDp("label-to-message (m3.top - label.bottom)", default, m3.top - l3.bottom)
        // (d) centred on the list.
        val list = bounds(ConversationTags.LIST)
        assertTrue(
            "label centre ${dp(l3.center.x)} dp vs list centre ${dp(list.center.x)} dp",
            abs(dp(l3.center.x) - dp(list.center.x)) <= TOLERANCE_DP,
        )
        // (e) the text, from the injected clock and the format's own zone.
        node(ConversationTags.timeLabel("m3")).assertTextEquals("Today · 13:26")
        assertEquals(
            "Today · 13:26",
            format.dayTimeLabels { clock }.format(rows[3].sentAt),
        )
        // The first message of a whole conversation is labelled too.
        node(ConversationTags.timeLabel("m0")).assertTextEquals("Today · 10:00")
        // No label inside the quick and the 25-minute stretches.
        node(ConversationTags.timeLabel("m1")).assertDoesNotExist()
        node(ConversationTags.timeLabel("m2")).assertDoesNotExist()
    }

    private fun assertLabelStyleAndSemantics() {
        val node = node(ConversationTags.timeLabel("m3"))
        val config = node.fetchSemanticsNode().config
        assertEquals(listOf("Today · 13:26"), config[SemanticsProperties.ContentDescription])
        // Hidden so TalkBack reads the label once, from its role-carrying view (assertSeparatorNodeInfo).
        assertTrue("drawn label not hidden from accessibility", config.contains(SemanticsProperties.HideFromAccessibility))
        val results = mutableListOf<TextLayoutResult>()
        val read = config[SemanticsActions.GetTextLayoutResult].action
        assertTrue("no text layout to read the style from", read != null && read(results) && results.isNotEmpty())
        val style = results.first().layoutInput.style
        assertEquals("font size", 12.sp, style.fontSize)
        assertEquals("font weight", FontWeight.W600, style.fontWeight)
        assertEquals("colour (muted)", expectedMuted, style.color)
        assertSeparatorNodeInfo()
    }

    /** What Android hands accessibility services for the label: content description = text, role = "Separator". */
    private fun assertSeparatorNodeInfo() {
        val tag = ConversationTags.timeLabel("m3")
        val drawn = label("m3")
        var found: View? = null
        var description: CharSequence? = null
        var role: CharSequence? = null
        var important = false
        var size = 0 to 0
        // Read on the main thread, asserted here: a failure thrown on the main thread would crash the process.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = root?.rootView?.findViewWithTag<View>(tag) ?: return@runOnMainSync
            found = view
            val info = AccessibilityNodeInfoCompat.wrap(view.createAccessibilityNodeInfo())
            description = info.contentDescription
            role = info.roleDescription
            important = view.isImportantForAccessibility
            size = view.width to view.height
        }
        assertNotNull("no accessibility view tagged $tag", found)
        assertTrue("the view is a ${found?.javaClass?.simpleName}", found is TimeLabelAccessibilityView)
        assertEquals("node info content description", "Today · 13:26", description?.toString())
        assertEquals("node info role description", "Separator", role?.toString())
        assertTrue("the label view is not important for accessibility", important)
        assertTrue(
            "label view ${size.first}x${size.second} px vs drawn label ${drawn.width}x${drawn.height} px",
            abs(size.first - drawn.width) <= 1f && abs(size.second - drawn.height) <= 1f,
        )
    }

    @Test
    fun phoneGapsMeasure10And12And20DpWithTheLabelAboveTheLongPause() {
        show()
        assertGaps()
    }

    @Test
    fun phoneLabelIs12Sp600MutedWithDescriptionAndSeparatorRole() {
        show()
        assertLabelStyleAndSemantics()
    }

    @Test
    fun tabletWidthKeepsThe10DpDefaultAnd12And20DpGaps() {
        show(tablet = true)
        val list = dp(bounds(ConversationTags.LIST).width)
        assertTrue("the list measured $list dp wide, not an expanded width (840 dp)", list >= EXPANDED_WIDTH)
        assertGaps()
    }

    @Test
    fun tabletLabelIs12Sp600MutedWithDescriptionAndSeparatorRole() {
        show(tablet = true)
        assertLabelStyleAndSemantics()
    }

    @Test
    fun oldestLoadedRowOfAWindowThatMayHideOlderRowsGetsNoFirstMessageLabel() {
        show(olderMessagesMayExist = true)
        node(ConversationTags.timeLabel("m0")).assertDoesNotExist()
        // The pause before m3 is unaffected.
        node(ConversationTags.timeLabel("m3")).assertTextEquals("Today · 13:26")
    }

    private companion object {
        const val TOLERANCE_DP = 0.5f
        const val TABLET_WIDTH = 1180
        const val TABLET_HEIGHT = 820
        const val EXPANDED_WIDTH = 840f
    }
}
