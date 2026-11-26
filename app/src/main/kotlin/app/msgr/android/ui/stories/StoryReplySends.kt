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
 *
 * One send of each kind at a time: a Send while a reply is still being queued, or a React while a reaction is still
 * going out, is ignored — so repeated taps never send duplicate envelopes or store duplicate rows.
 *
 * A draft belongs to the story it was typed on (review round 2): Send for another story sends nothing, and [showing]
 * empties the field when the viewer moves on, so text written for one author never reaches the next one. Focus and the
 * in-flight guards are kept across stories, so the playback hold and the duplicate protection carry over.
 */
internal class StoryReplyBarState {
    var focused by mutableStateOf(false)
    var draft by mutableStateOf("")
    private var draftStory: StoryIdentity? = null
    private var replying = false
    private var reacting = false

    /** The viewer now shows [story]: a draft typed on another story is dropped. */
    fun showing(story: StoryIdentity) {
        if (draftStory != null && draftStory != story) {
            draft = ""
            draftStory = null
        }
    }

    /** The bar's events, sending for the story [current] names at the time of the tap. */
    fun actions(
        scope: CoroutineScope,
        context: Context,
        sends: StoryReplySends,
        current: () -> StoryIdentity,
    ) = StoryReplyActions(
        onDraft = {
            draft = it
            draftStory = current()
        },
        onFocus = { focused = it },
        onSend = {
            val body = draft
            val story = current()
            if (body.isNotBlank() && story == draftStory && !replying) {
                replying = true
                scope.launch { reply(context, sends, story, body) }
            }
        },
        onReact = { emoji ->
            val story = current()
            if (!reacting) {
                reacting = true
                scope.launch { react(context, sends, story, emoji) }
            }
        },
    )

    private suspend fun reply(
        context: Context,
        sends: StoryReplySends,
        story: StoryIdentity,
        body: String,
    ) {
        try {
            if (sends.reply(context, story, body) && draft == body) draft = ""
        } finally {
            replying = false
        }
    }

    private suspend fun react(
        context: Context,
        sends: StoryReplySends,
        story: StoryIdentity,
        emoji: String,
    ) {
        try {
            sends.react(context, story, emoji)
        } finally {
            reacting = false
        }
    }
}

/**
 * The reply field's name for [selection], read once when the story shows (MSGR-11.187-ANDROID): a person's story is
 * named by its own row, so it reads nothing; only a group story's author reads [rows] (and [contactTitle]) once. A
 * failed read falls back to THIS story's placeholder ([storyAuthorFirstName] with no rows), never another story's name.
 */
internal suspend fun storyReplyAuthorName(
    selection: StorySelection,
    rows: suspend () -> List<ConversationRow>,
    contactTitle: suspend (String) -> String?,
    guard: suspend (suspend () -> String) -> String? = { Messaging.guarded("story_reply_name_failed", it) },
): String {
    val placeholder = storyAuthorFirstName(selection, emptyList())
    if (selection.row.owner !is StoryOwner.Group) return placeholder
    return guard { storyAuthorFirstName(selection, rows(), contactTitle(selection.story.authorAci)) } ?: placeholder
}

/**
 * The first name the reply field addresses ("Reply to Mara…"): a person's row title, or — for a group story, whose row
 * is the group — the author's direct conversation title, else [authorContactTitle] (the author's contact title, for a
 * fellow member never messaged 1:1); "Unknown" when there is none, never an aci.
 */
internal fun storyAuthorFirstName(
    selection: StorySelection,
    rows: List<ConversationRow>,
    authorContactTitle: String? = null,
): String {
    val title =
        when (selection.row.owner) {
            is StoryOwner.Person -> selection.row.title
            is StoryOwner.Group ->
                rows.firstOrNull { it.kind == ConversationKind.Direct && it.peerAci == selection.story.authorAci }
                    ?.title
                    ?: authorContactTitle
        }
    return ContactTitle.firstName(title?.takeIf { it.isNotBlank() } ?: ContactTitle.UNKNOWN)
}
