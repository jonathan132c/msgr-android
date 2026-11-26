package app.msgr.android.ui.stories

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.msgr.android.messaging.Messaging
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.profile.ContactTitle
import app.msgr.core.stories.StoryIdentity
import app.msgr.core.stories.StoryOwner
import app.msgr.core.stories.StoryReplyResult
import app.msgr.core.stories.StorySelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Where the viewer's reply bar sends (MSGR-23.5-ANDROID): production goes through the messaging runtime's
 * [app.msgr.android.messaging.StoryReplyRuntime] — each a single 1:1 envelope to the story's author; a test passes a
 * recording one. True when the reply was queued / the reaction sent, so the route clears the field.
 */
interface StoryReplySends {
    suspend fun reply(
        context: Context,
        story: StoryIdentity,
        body: String,
    ): Boolean

    suspend fun react(
        context: Context,
        story: StoryIdentity,
        emoji: String,
    ): Boolean

    /** The messaging runtime's sends; nothing is sent without a registered device. */
    object Production : StoryReplySends {
        override suspend fun reply(
            context: Context,
            story: StoryIdentity,
            body: String,
        ): Boolean = Messaging.guarded("story_reply_failed") {
            Messaging.get(context)?.storyReplies?.reply(context, story, body)
        } is StoryReplyResult.Done

        override suspend fun react(
            context: Context,
            story: StoryIdentity,
            emoji: String,
        ): Boolean = Messaging.guarded("story_react_failed") {
            Messaging.get(context)?.storyReplies?.react(story, emoji)
        } is StoryReplyResult.Done
    }
}

/**
 * The open viewer's reply bar (MSGR-23.5-ANDROID): a focused field holds the story like a long press ([focused] is a
 * term of the route's `running`), and the draft clears once its reply was queued. Sends run in the viewer's own
 * [CoroutineScope], so one still running when the viewer closes (Stories turned off) is cancelled with it.
 */
internal class StoryReplyBarState {
    var focused by mutableStateOf(false)
    var draft by mutableStateOf("")

    /** The bar's events, sending for the story [current] names at the time of the tap. */
    fun actions(
        scope: CoroutineScope,
        context: Context,
        sends: StoryReplySends,
        current: () -> StoryIdentity,
    ) = StoryReplyActions(
        onDraft = { draft = it },
        onFocus = { focused = it },
        onSend = {
            val body = draft
            val story = current()
            if (body.isNotBlank()) {
                scope.launch { if (sends.reply(context, story, body) && draft == body) draft = "" }
            }
        },
        onReact = { emoji ->
            val story = current()
            scope.launch { sends.react(context, story, emoji) }
        },
    )
}

/**
 * The first name the reply field addresses ("Reply to Mara…"): a person's row title, or — for a group story, whose row
 * is the group — the author's direct conversation title; "Unknown" when there is none, never an aci.
 */
internal fun storyAuthorFirstName(
    selection: StorySelection,
    rows: List<ConversationRow>,
): String {
    val title =
        when (selection.row.owner) {
            is StoryOwner.Person -> selection.row.title
            is StoryOwner.Group ->
                rows.firstOrNull { it.kind == ConversationKind.Direct && it.peerAci == selection.story.authorAci }
                    ?.title
        }
    return ContactTitle.firstName(title?.takeIf { it.isNotBlank() } ?: ContactTitle.UNKNOWN)
}
