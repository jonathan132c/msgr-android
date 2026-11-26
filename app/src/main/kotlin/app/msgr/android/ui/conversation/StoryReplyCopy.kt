package app.msgr.android.ui.conversation

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredStoryQuote
import app.msgr.core.messaging.StoryQuoteKind
import app.msgr.core.messaging.StoryQuotes
import java.util.Locale

/**
 * The conversation copy of MSGR-23.5-ANDROID's story replies and reactions, as templates read from string resources
 * ([rememberStoryReplyCopy]) so the rules below stay pure and JVM-testable (StoryConversationTest).
 */
internal data class StoryReplyCopy(
    /** "Story · %1$s": the sender's quote of someone else's story. */
    val theirs: String,
    /** "Your story · %1$s": the author's quote of a reply to their own story. */
    val yours: String,
    val photo: String,
    val video: String,
    val unavailable: String,
    /** "You reacted %1$s to %2$s's story". */
    val reactedByYou: String,
    /** "%1$s reacted %2$s to your story". */
    val reactedByPeer: String,
)

/** The resource templates of [StoryReplyCopy], in this locale. */
@Composable
internal fun rememberStoryReplyCopy() = StoryReplyCopy(
    theirs = stringResource(R.string.story_quote_theirs),
    yours = stringResource(R.string.story_quote_yours),
    photo = stringResource(R.string.story_viewer_photo),
    video = stringResource(R.string.story_viewer_video),
    unavailable = stringResource(R.string.story_quote_unavailable),
    reactedByYou = stringResource(R.string.story_reaction_by_you),
    reactedByPeer = stringResource(R.string.story_reaction_by_peer),
)

/**
 * The quote block's one line for [quote] at [now]: "Story · <first line | Photo | Video>" on the sender, "Your story ·
 * …" on the author ([selfAci] wrote the story), "Story no longer available" once the story is gone AT its expiry — or
 * was never on this device when the row was written.
 */
internal fun storyQuoteText(
    quote: StoredStoryQuote,
    selfAci: String,
    now: Long,
    copy: StoryReplyCopy,
): String {
    if (!StoryQuotes.isAvailable(quote, now)) return copy.unavailable
    val excerpt =
        when (quote.kind) {
            StoryQuoteKind.Photo -> copy.photo
            StoryQuoteKind.Video -> copy.video
            else -> quote.excerpt.orEmpty()
        }
    return String.format(Locale.ROOT, if (quote.authorAci == selfAci) copy.yours else copy.theirs, excerpt)
}

/**
 * A story reaction row's sentence: "You reacted ❤️ to Mara Okafor's story" when this account reacted, else "<Name>
 * reacted ❤️ to your story" — [peerTitle] is the 1:1 conversation's title either way.
 */
internal fun storyReactionText(
    row: MessageRow,
    selfAci: String,
    peerTitle: String,
    copy: StoryReplyCopy,
): String {
    val emoji = row.body.orEmpty()
    return if (row.senderAci == selfAci) {
        String.format(Locale.ROOT, copy.reactedByYou, emoji, peerTitle)
    } else {
        String.format(Locale.ROOT, copy.reactedByPeer, peerTitle, emoji)
    }
}

/**
 * A story reply's quote block in its bubble: one line, "Story · <excerpt>" / "Your story · <excerpt>", or "Story no
 * longer available" once the story expired on [ConversationUiState.clock] — in the message quote's look.
 */
@Composable
internal fun StoryQuote(
    message: MessageRow,
    state: ConversationUiState,
    accentProgress: Float,
) {
    val quote = message.storyQuote ?: return
    val text = storyQuoteText(quote, state.selfAci, state.clock(), rememberStoryReplyCopy())
    QuoteBlock(author = null, text, accentProgress, Modifier.testTag(ConversationTags.storyQuote(message.id)))
}

/** The story reaction system row (MSGR-23.5-ANDROID): centred and muted without a bubble, like "You added …". */
@Composable
internal fun StoryReactionRow(
    message: MessageRow,
    state: ConversationUiState,
) {
    Text(
        text = storyReactionText(message, state.selfAci, state.title, rememberStoryReplyCopy()),
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().testTag(ConversationTags.message(message.id)),
    )
}
