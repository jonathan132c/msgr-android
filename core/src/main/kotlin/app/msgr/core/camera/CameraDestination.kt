package app.msgr.core.camera

/**
 * Where the camera's capture goes once it is taken (MSGR-31.21-ANDROID): the ONE camera route takes this as its
 * navigation argument, so the chat list, a conversation and Stories open the same camera, edit and privacy code and
 * differ only in what the review offers. Pure (no Android types) so every kind and the token's round trip are
 * JVM-tested.
 *
 * The [token] is what travels in the route: `chats`, `conversation:<id>` or `stories`. A conversation id is
 * everything after the first ':', so ids holding ':' or '/' survive. [parse] answers null for anything else, and the
 * caller refuses it loudly instead of guessing a destination.
 */
sealed interface CameraDestination {
    val token: String

    /** Whether the review sends straight to one conversation (no "Send to" sheet). */
    val sendsDirect: Boolean get() = this is Conversation

    /**
     * Whether the camera's photo picker button hands off to the story composer's own picker instead of opening the
     * camera's picker into its review (MSGR-31.11-ANDROID). The ONE rule: only the Stories entry does.
     */
    val picksIntoStoryComposer: Boolean get() = this is Stories

    /** The chat list's camera: the review offers the full "Send to" sheet. */
    data object ChatList : CameraDestination {
        override val token: String = "chats"
    }

    /** One conversation's camera: the review's Send goes to [id] only. The id is a conversation id, never printed. */
    data class Conversation(
        val id: String,
    ) : CameraDestination {
        override val token: String = "$CONVERSATION_PREFIX$id"

        override fun toString(): String = "Conversation"
    }

    /**
     * The Stories tab's camera (MSGR-31.11-ANDROID): the review is the full sheet with My story preselected
     * ([SendSheetRules.preselected]), and the camera's photo picker button hands off to the story composer's picker
     * ([picksIntoStoryComposer]).
     */
    data object Stories : CameraDestination {
        override val token: String = "stories"
    }

    companion object {
        /** The route's navigation argument name. */
        const val ARG = "destination"

        private const val CONVERSATION_PREFIX = "conversation:"

        /** The destination [token] names, or null when it is absent, blank, unknown or a conversation with no id. */
        fun parse(token: String?): CameraDestination? = when {
            token == null -> null
            token == ChatList.token -> ChatList
            token == Stories.token -> Stories
            token.startsWith(CONVERSATION_PREFIX) ->
                token.removePrefix(CONVERSATION_PREFIX).takeIf { it.isNotBlank() }?.let(::Conversation)
            else -> null
        }
    }
}
