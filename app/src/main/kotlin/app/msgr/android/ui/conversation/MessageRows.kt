package app.msgr.android.ui.conversation

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.timeGapAbove
import app.msgr.android.ui.theme.timeLabel
import app.msgr.android.ui.theme.timeLabelToMessage
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.conversation.DayTimeLabelFormatter
import app.msgr.core.conversation.TimeGap
import app.msgr.core.conversation.TimeGaps

/** What [messageRows] needs to move its rows (MSGR-21.1-ANDROID): the running entrances and the item placement. */
internal class MessageRowMotion(
    val entrances: MessageEntrances,
    val placement: FiniteAnimationSpec<IntOffset>?,
    val probe: MessageMotionProbe?,
)

/**
 * The messages of [MessageList], newest first (the reversed list's bottom). Each row is placed by `animateItem()`
 * ([MessageRowMotion.placement]) with no fade in or out: an entering row's opacity is its entrance's, and a removed
 * row leaves at once.
 *
 * MSGR-34.1-ANDROID: the space above a row follows [TimeGaps] on its predecessor's send time. The extra space and the
 * day-and-time label ([labels]) live INSIDE the row's own keyed item, so no lazy item is added and every index, key,
 * scroll anchor and entrance keeps meaning what it did.
 *
 * MSGR-11.262-ANDROID: the entrance is split across that one item. The item's own height grows from 0
 * ([messageEntranceHeight]) so older rows glide as before, but only the BUBBLE inside it takes the offset, scale and
 * fade ([messageEntranceLayer]); the label and the gap above are not transformed.
 */
internal fun LazyListScope.messageRows(
    state: ConversationUiState,
    format: ConversationFormat,
    labels: DayTimeLabelFormatter,
    actions: ConversationActions,
    motion: MessageRowMotion,
) {
    val newestFirst = state.messages.asReversed()
    itemsIndexed(newestFirst, key = { _, message -> message.id }) { index, message ->
        // Looked up, not remembered in the item: a recycled or re-entering row finds no finished entrance.
        val entrance = motion.entrances.of(message.id)
        val previous = newestFirst.getOrNull(index + 1)
        // The oldest LOADED row is not the conversation's first while older pages may exist: it keeps the default
        // spacing and no label until the true first row is loaded.
        val pageBoundary = previous == null && state.olderMessagesMayExist
        val gap = if (pageBoundary) TimeGap.Default else TimeGaps.between(previous, message)
        Column(
            modifier =
            Modifier
                .animateItem(fadeInSpec = null, placementSpec = motion.placement, fadeOutSpec = null)
                .messageEntranceHeight(entrance)
                .padding(top = (MsgrDimens.timeGapAbove(gap) - MsgrDimens.messageGap).coerceAtLeast(0.dp)),
        ) {
            if (gap.labelled) {
                DayTimeLabel(
                    text = labels.format(message.sentAt),
                    messageId = message.id,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(MsgrDimens.timeLabelToMessage))
            }
            // Only the bubble slides, scales and fades (MSGR-11.262-ANDROID); the label and gap above it are revealed
            // by the row's height growth, and show at full opacity with motion removed.
            Box(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .messageEntranceLayer(message.id, entrance, motion.probe, LocalLayoutDirection.current),
            ) {
                CompositionLocalProvider(LocalMessageEntrance provides entrance) {
                    MessageItem(message, state, format, actions)
                }
            }
        }
    }
}

/**
 * A day-and-time label (MSGR-34.1-ANDROID), the artboard's `role="separator" aria-label="<text>"`: centred, muted,
 * Hanken 12 sp at 600. Compose semantics have no separator [androidx.compose.ui.semantics.Role] and no role
 * description, so the drawn text is hidden from accessibility (its text layout stays for tests) and a same-size
 * [TimeLabelAccessibilityView] carries what TalkBack reads: the text as content description and "Separator" as the
 * AccessibilityNodeInfo's role description.
 */
@Composable
internal fun DayTimeLabel(
    text: String,
    messageId: String,
    modifier: Modifier = Modifier,
) {
    val tag = ConversationTags.timeLabel(messageId)
    val role = stringResource(R.string.conversation_time_label_role)
    Box(modifier) {
        Text(
            text = text,
            style = MsgrTypography.timeLabel,
            color = MsgrColors.timeLabel,
            modifier =
            Modifier
                .testTag(tag)
                .semantics {
                    contentDescription = text
                    hideFromAccessibility()
                },
        )
        AndroidView(
            factory = { TimeLabelAccessibilityView(it) },
            // Non-null so a scrolled-out label's View is reused; update below resets every field it reads.
            onReset = {},
            update = {
                it.tag = tag
                it.contentDescription = text
                it.role = role
            },
            modifier = Modifier.matchParentSize(),
        )
    }
}

/**
 * The accessibility node of a [DayTimeLabel]: draws nothing, reads as its content description with [role] as the
 * role description (`AccessibilityNodeInfoCompat.setRoleDescription`), the Android form of ARIA's separator role.
 */
internal class TimeLabelAccessibilityView
@JvmOverloads
constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    var role: String = ""

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        ViewCompat.setAccessibilityDelegate(
            this,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.roleDescription = role
                }
            },
        )
    }
}
