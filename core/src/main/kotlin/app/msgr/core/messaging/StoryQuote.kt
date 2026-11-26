package app.msgr.core.messaging

import app.msgr.core.content.StoryContext
import app.msgr.core.stories.StoredStory

/** What kind of story a reply quotes (MSGR-23.5-ANDROID), stored as message_story_quotes.kind. */
enum class StoryQuoteKind(
    val sql: String,
) {
    /** A text story: the quote shows its first line ([StoredStoryQuote.excerpt]). */
    Text("text"),

    /** A photo story: the quote shows "Photo". */
    Photo("photo"),

    /** A video story: the quote shows "Video". */
    Video("video"),
    ;

    /** Lookup from the stored TEXT. */
    companion object {
        /** The kind stored as [sql]; null (nothing resolved) for an unknown or missing value. */
        fun fromSql(sql: String?): StoryQuoteKind? = entries.firstOrNull { it.sql == sql }
    }
}

/**
 * The story a text replies to (MSGR-23.5-ANDROID; migration 0019's message_story_quotes row), resolved ONCE when the
 * row is written — on the sender against the story it replied from, on the author against its own story — so the
 * conversation renders its quote without a live story lookup: [authorAci] + [storyTimestamp] are what the wire's
 * `storyContext` names; [kind] / [excerpt] / [expiresAt] are null when this device did not hold the story then.
 *
 * toString prints ids only: the excerpt is story content.
 */
data class StoredStoryQuote(
    val authorAci: String,
    val storyTimestamp: Long,
    val kind: StoryQuoteKind? = null,
    val excerpt: String? = null,
    val expiresAt: Long? = null,
) {
    /** The wire form a resend carries: author and timestamp only. */
    val context: StoryContext get() = StoryContext(authorAci, storyTimestamp)

    override fun toString(): String = "StoredStoryQuote(storyTimestamp=$storyTimestamp, kind=$kind)"
}

/**
 * Where the stored quotes' story text goes when the story does (MSGR-23.5-ANDROID): another user's 24-hour story text
 * must not outlive the story in the replier's database, so [app.msgr.core.stories.StoryExpiry] calls [scrubExcerpts]
 * with the same `now` it deletes stories at, and with null when the Stories switch clears every story. Implemented by
 * [InMemoryMessageStore] and :app's MessageDao (message_story_quotes); the quote row, its ids, kind and expiresAt stay.
 */
fun interface StoryQuoteExcerpts {
    /**
     * Nulls the excerpt of every stored quote whose expiresAt is at or before [expiredBy] (gone AT expiresAt, like the
     * story), or of every quote when [expiredBy] is null; returns how many changed.
     */
    fun scrubExcerpts(expiredBy: Long?): Int
}

/** The ONE story-quote rule (MSGR-23.5-ANDROID): what a reply row keeps, and whether its story still shows. */
object StoryQuotes {
    /** [story]'s quote for a reply naming ([authorAci], [timestamp]); kind and excerpt unresolved without the story. */
    fun of(
        authorAci: String,
        timestamp: Long,
        story: StoredStory?,
    ): StoredStoryQuote {
        if (story == null) return StoredStoryQuote(authorAci, timestamp)
        val attachment = story.attachment
        val kind =
            when {
                attachment == null -> StoryQuoteKind.Text
                attachment.contentType.startsWith(VIDEO_PREFIX, ignoreCase = true) -> StoryQuoteKind.Video
                else -> StoryQuoteKind.Photo
            }
        val excerpt = story.text?.body?.let(::firstLine)
        return StoredStoryQuote(authorAci, timestamp, kind, excerpt, story.expiresAt)
    }

    /**
     * The quote an INCOMING reply keeps: only when its `storyContext` names [selfAci] as the author (the shared
     * contract — a reply naming anyone else stays a plain text), resolved against this account's own story.
     */
    fun incoming(
        context: StoryContext?,
        selfAci: String,
        ownStory: (authorAci: String, timestamp: Long) -> StoredStory?,
    ): StoredStoryQuote? {
        if (context == null || context.authorAci != selfAci) return null
        return of(context.authorAci, context.timestamp, ownStory(context.authorAci, context.timestamp))
    }

    /**
     * True while [quote]'s story still shows at [now]: resolved, and gone AT its expiresAt like the story itself — or
     * once its text was scrubbed ([StoryQuoteExcerpts]; a text quote with no excerpt is a story the Stories switch
     * cleared before its expiry).
     */
    fun isAvailable(
        quote: StoredStoryQuote,
        now: Long,
    ): Boolean {
        val expiresAt = quote.expiresAt ?: return false
        val scrubbed = quote.kind == StoryQuoteKind.Text && quote.excerpt == null
        return quote.kind != null && now < expiresAt && !scrubbed
    }

    /** [body]'s first line, trimmed; the whole body when it has one line. */
    fun firstLine(body: String): String = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    private const val VIDEO_PREFIX = "video/"
}
