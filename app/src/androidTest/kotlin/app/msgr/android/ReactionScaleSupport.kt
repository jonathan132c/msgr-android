package app.msgr.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.abs

/**
 * MSGR-5.23-ANDROID's measurements of the long-press reaction bar, shared by [ConversationReactionScaleTest] (the
 * route over msgr.db) and [ReactionBarNarrowTest] (the stateless menu at 320dp).
 *
 * The "previous" size is what the bar rendered before the change: each emoji at [MsgrTypography.body] (15sp). It is
 * measured here with the app's own fonts and the screen's density, so the 1.5x is checked against the old rendering,
 * not against the new token.
 */

/** The bar's six quick emoji, as Reactions.QUICK lists them. */
val QUICK_EMOJI = listOf("👍", "❤", "😂", "😮", "😢", "🙏")

/** The enlarged emoji size: 1.5x the previous 15sp. */
val ENLARGED_EMOJI_SIZE = 22.5.sp

/** Rounding slack for one measured edge: each side is ceil'd to whole pixels separately. */
const val MEASURE_SLACK_PX = 2

fun reactWith(emoji: String): String = targetContext().getString(R.string.conversation_react_with, emoji)

fun moreEmoji(): String = targetContext().getString(R.string.conversation_more_emoji)

/** The emoji Text inside the quick-bar button for [emoji] (unmerged tree: the Text's own node). */
fun ComposeContentTestRule.emojiText(emoji: String): SemanticsNodeInteraction = onNode(
    hasText(emoji) and hasParent(hasContentDescription(reactWith(emoji))) and inMenu,
    useUnmergedTree = true,
)

/** The quick-bar button for [emoji], or "More reactions" for null. */
fun ComposeContentTestRule.barTarget(emoji: String?): SemanticsNodeInteraction {
    val description = emoji?.let(::reactWith) ?: moreEmoji()
    return onNode(hasContentDescription(description) and inMenu)
}

private val inMenu = hasAnyAncestor(hasTestTag(ConversationTags.MESSAGE_MENU))

/** The node's own text layout, as Compose laid it out. */
fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
    val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
    val results = mutableListOf<TextLayoutResult>()
    assertTrue("GetTextLayoutResult returned nothing", action != null && action(results))
    return results.single()
}

/**
 * Asserts every quick emoji renders at [ENLARGED_EMOJI_SIZE] and its measured box is 1.5x the box the same emoji takes
 * at the previous [MsgrTypography.body] (+-[MEASURE_SLACK_PX] each way), with no overflow and inside its button.
 */
fun ComposeContentTestRule.assertQuickEmojiEnlarged() {
    val measurer = TextMeasurer(createFontFamilyResolver(targetContext()), density, LayoutDirection.Ltr)
    QUICK_EMOJI.forEach { emoji ->
        val text = emojiText(emoji)
        val layout = text.textLayout()
        val previous = measurer.measure(emoji, style = MsgrTypography.body).size
        val now = layout.size
        assertTrue(
            "$emoji width ${now.width}px is not 1.5x the previous ${previous.width}px",
            abs(now.width - previous.width * 3 / 2f) <= MEASURE_SLACK_PX,
        )
        assertTrue(
            "$emoji height ${now.height}px is not 1.5x the previous ${previous.height}px",
            abs(now.height - previous.height * 3 / 2f) <= MEASURE_SLACK_PX,
        )
        assertEquals("$emoji font size", ENLARGED_EMOJI_SIZE, layout.layoutInput.style.fontSize)
        // Clipping is judged by the laid-out glyph's bounds against its 44dp button, not TextLayoutResult.didOverflow*:
        // the result GetTextLayoutResult hands back reported an overflow for a glyph 1.5x of ~15sp, far inside 44dp.
        val glyph = text.getUnclippedBoundsInRoot()
        val button = barTarget(emoji).getUnclippedBoundsInRoot()
        assertTrue("$emoji $glyph is clipped by its button $button", glyph.isInside(button))
    }
}

/** Asserts the seven bar targets are each at least 44dp, pairwise apart, and inside the menu sheet. */
fun ComposeContentTestRule.assertBarTargetsFit() {
    val sheet = onNode(hasTestTag(ConversationTags.MESSAGE_MENU)).getUnclippedBoundsInRoot()
    val targets = (QUICK_EMOJI + listOf<String?>(null)).associateWith { barTarget(it).getUnclippedBoundsInRoot() }
    targets.forEach { (emoji, box) ->
        val name = emoji ?: "More reactions"
        assertTrue("$name $box is narrower than 44dp", box.right - box.left >= MinTouchTarget - 0.5.dp)
        assertTrue("$name $box is shorter than 44dp", box.bottom - box.top >= MinTouchTarget - 0.5.dp)
        assertTrue("$name $box leaves the sheet $sheet", box.isInside(sheet))
    }
    val boxes = targets.entries.toList()
    boxes.forEachIndexed { i, a ->
        boxes.drop(i + 1).forEach { b ->
            val apart = a.value.right <= b.value.left + 0.5.dp || b.value.right <= a.value.left + 0.5.dp
            assertTrue("${a.key ?: "+"} ${a.value} overlaps ${b.key ?: "+"} ${b.value}", apart)
        }
    }
}

private fun DpRect.isInside(outer: DpRect): Boolean {
    val slack = 0.5.dp
    val horizontally = left >= outer.left - slack && right <= outer.right + slack
    val vertically = top >= outer.top - slack && bottom <= outer.bottom + slack
    return horizontally && vertically
}
