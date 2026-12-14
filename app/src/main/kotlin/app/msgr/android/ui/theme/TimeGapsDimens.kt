package app.msgr.android.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.msgr.core.conversation.TimeGap

// Time gaps and day-and-time labels in a conversation (MSGR-34.1-ANDROID — design/msgr/TimeGapsConversation.dc.html
// and TimeGapsTablet.dc.html). MsgrDimens.kt sits at the 800-line cap, so this block lives beside it as extension
// properties of the same MsgrDimens / MsgrColors / MsgrTypography objects (ChatListTypingDimens.kt's pattern): callers
// read MsgrDimens.<name>, and this file is the only place the values live, ready to be swapped for design-system
// tokens.
//
// The artboard's CSS, verbatim:
//   <div role="separator" aria-label="Today · 13:30"
//        style="align-self: center; margin-top: 10px; font-size: 12px; font-weight: 600; color: var(--muted)">
//   the list: display: flex; flex-direction: column; justify-content: flex-end; gap: 10px (phone; 12px on the tablet
//   artboard, where the separator's margin-top is 8px)
//   a message after a pause: margin-top: 10px (more than 20 minutes)
//
// Deliberate departure, recorded in docs/evidence/msgr-34-1-android.md: the artboard draws 20px above the 14:02 bubble
// (the 10px gap plus its 10px margin) after a 32 minute pause, but the ticket's rule is 12dp from 20 minutes to 2 hours
// and 20dp (with the label) beyond, and the default stays the list's own 10dp on every width. The ticket's numbers win.

/** The label: Hanken 12 sp at weight 600, as the artboard's separator (the meta style, semibold). */
val MsgrTypography.timeLabel: TextStyle get() = meta.copy(fontWeight = FontWeight.SemiBold)

/** The label's colour: the palette's muted, as the artboard's `var(--muted)`. */
val MsgrColors.timeLabel: Color
    @Composable @ReadOnlyComposable
    get() = muted

/** The gap above a message 20 minutes up to and including 2 hours after the previous one (MSGR-34.1's 12dp rule). */
val MsgrDimens.timeGapWide: Dp get() = 12.dp

/** The gap above a labelled message, more than 2 hours after the previous one or the first (MSGR-34.1's 20dp rule). */
val MsgrDimens.timeGapLabelled: Dp get() = 20.dp

/**
 * The space between the previous row and a row whose [gap] is [TimeGap]: the list's default [MsgrDimens.messageGap]
 * for "default", else this file's own size. MSGR-11.262-ANDROID: the sizes moved here from :core's TimeGap, so this
 * `when` is exhaustive with no else and the header's "only place the values live" is true.
 */
fun MsgrDimens.timeGapAbove(gap: TimeGap): Dp = when (gap) {
    TimeGap.Default -> messageGap
    TimeGap.Wide -> timeGapWide
    TimeGap.Labelled -> timeGapLabelled
}

/** The space between a label and the message under it: the list's ordinary 10 dp gap. */
val MsgrDimens.timeLabelToMessage: Dp get() = messageGap
