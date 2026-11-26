package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.log.MsgrLogger
import app.msgr.core.stories.StoryIdentity
import app.msgr.core.stories.StoryReplies
import app.msgr.core.stories.StoryReplyResult

/**
 * The story viewer's reply bar over :core's [StoryReplies] (MSGR-23.5-ANDROID), main-safe: a reply only queues (store
 * work off the protocol lock, like the composer's send) and wakes the outbox; a reaction is a send, so it runs under
 * the protocol lock. Both are refused, sending nothing, while the author's changed safety number waits to be accepted
 * — the composer's gate ([MessagingRuntime.send]).
 */
class StoryReplyRuntime internal constructor(
    private val replies: StoryReplies,
    /** True while [authorAci]'s key changed unaccepted (blocking; run off the main thread). */
    private val isSafetyNumberChanged: (authorAci: String) -> Boolean,
) {
    /** Queues [body] as a private reply to [story] in its author's 1:1 conversation. */
    suspend fun reply(
        context: Context,
        story: StoryIdentity,
        body: String,
    ): StoryReplyResult {
        val result =
            Messaging.storeWork {
                if (isSafetyNumberChanged(story.authorAci)) refused() else replies.reply(story, body)
            }
        if (result is StoryReplyResult.Done) {
            OutboxRunner.start(context)
            ExpiryRunner.wake()
        }
        return result
    }

    /** Sends [emoji] as a private story reaction to [story]'s author. */
    suspend fun react(
        story: StoryIdentity,
        emoji: String,
    ): StoryReplyResult = Messaging.protocolWork {
        if (isSafetyNumberChanged(story.authorAci)) refused() else replies.react(story, emoji)
    }

    private fun refused(): StoryReplyResult {
        MsgrLogger.warn(TAG, "story_reply_refused_identity_changed")
        return StoryReplyResult.Refused()
    }

    private companion object {
        const val TAG = "msgr.stories"
    }
}
