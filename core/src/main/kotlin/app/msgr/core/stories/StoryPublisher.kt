package app.msgr.core.stories

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.SendResult

/** What a story says (MSGR-23.8-ANDROID). toString prints the kind only: the text, caption and link are content. */
sealed interface StoryDraft {
    /** The optional https link chip; null for none. */
    val linkUrl: String?

    /** A text story: [body] on one of the six backgrounds in [font]. */
    data class Text(
        val body: String,
        val background: String,
        val font: StoryFont,
        override val linkUrl: String? = null,
    ) : StoryDraft {
        override fun toString(): String = "StoryDraft.Text(font=${font.wire})"
    }

    /** A photo or video story: the media is uploaded through the publication's [StoryMediaUpload]. */
    data class Media(
        val caption: String? = null,
        override val linkUrl: String? = null,
    ) : StoryDraft {
        override fun toString(): String = "StoryDraft.Media"
    }
}

/** Uploads a media story's one encrypted blob and returns its pointer, or null when the upload failed. */
fun interface StoryMediaUpload {
    /**
     * Called at most once per successful publication: a retry reuses the pointer it returned. [timestamp] is the
     * story's own — the document is built with it — so a caller that keeps a local copy can name it after it.
     */
    suspend fun upload(timestamp: Long): AttachmentPointer?
}

/** Sends a group story through the group send path, once, with [Content.Story.groupId] set. True when it went out. */
fun interface GroupStorySend {
    /** One sender-key send of [story] to group [groupId]. */
    suspend fun send(
        groupId: String,
        story: Content.Story,
    ): Boolean
}

/** Runs one 1:1 story send where the protocol may be touched (the app: under its lock; tests: directly). */
fun interface StoryProtocolHop {
    /**
     * Runs [send] and returns its result, or null when it did not run it (the app: Stories switched off meanwhile).
     * Null is never "reached", so a retry still sends to that peer.
     */
    suspend fun run(send: () -> SendResult): SendResult?

    /** The hop with no lock. */
    companion object {
        /** Runs the send in place. */
        val Direct = StoryProtocolHop { it() }
    }
}

/** Why a publication did not post. */
enum class StoryPublishFailure {
    /** The media upload failed; nothing was sent. */
    Upload,

    /** At least one recipient (or the group) was not reached; a retry sends only to the ones still missing. */
    Delivery,

    /** The draft is not postable (an https-only link rule broke, a custom list is gone). */
    Invalid,
}

/** The outcome of [StoryPublisher.publish]. */
sealed interface StoryPublishResult {
    /** Every recipient was reached; [story] is the document that went out. */
    data class Posted(
        val story: Content.Story,
    ) : StoryPublishResult

    /** Not posted, for [reason]. */
    data class Failed(
        val reason: StoryPublishFailure,
    ) : StoryPublishResult
}

/**
 * One story being posted: its draft, audience and what is already done. It is kept across a retry, so a retry neither
 * uploads the media again nor sends to anyone already reached, and the document (and its timestamp) never changes.
 */
class StoryPublication(
    val draft: StoryDraft,
    val audience: Audience,
    internal val upload: StoryMediaUpload? = null,
) {
    init {
        require((draft is StoryDraft.Media) == (upload != null)) { "a media story, and only it, has an upload" }
    }

    /** The document built on the first attempt; null until then. */
    var story: Content.Story? = null
        internal set

    internal val reached: MutableSet<String> = mutableSetOf()

    override fun toString(): String = "StoryPublication(reached=${reached.size})"
}

/**
 * The ONE story send path (MSGR-23.8-ANDROID). A 1:1 audience goes through [sender] — the real MessageSender tags the
 * envelope `story` and repairs one 409/410 — to each recipient re-derived at send time ([StoryAudience.directPeers]);
 * a group goes through [groupSend] exactly once, never as 1:1 envelopes. Timestamps are max(clock, last + 1), so two
 * stories never share one. Logs event names only.
 */
// detekt LongParameterList: one port per collaborator (both senders, the list store, clock, lock hop and logging).
@Suppress("LongParameterList")
class StoryPublisher(
    private val selfAci: String,
    private val sender: ContentSender,
    private val groupSend: GroupStorySend,
    private val lists: StoryListStore,
    private val clock: () -> Long,
    private val hop: StoryProtocolHop = StoryProtocolHop.Direct,
    private val logger: Logger? = null,
) {
    private var lastTimestamp = 0L

    /** Posts [publication] against [conversations] as they are now; safe to call again after a failure. */
    suspend fun publish(
        publication: StoryPublication,
        conversations: List<ConversationRow>,
    ): StoryPublishResult = when (val built = publication.story?.let { Built.Ready(it) } ?: build(publication)) {
        is Built.Refused -> StoryPublishResult.Failed(built.reason)
        is Built.Ready -> deliver(publication, built.story.also { publication.story = it }, conversations)
    }

    private suspend fun deliver(
        publication: StoryPublication,
        story: Content.Story,
        conversations: List<ConversationRow>,
    ): StoryPublishResult {
        val reached =
            when (val audience = publication.audience) {
                is Audience.Group -> groupSend.send(audience.id, story)
                else -> fanOut(publication, story, conversations)
            }
        if (reached != true) logger?.warn(TAG, "story_publish_incomplete")
        return when (reached) {
            true -> StoryPublishResult.Posted(story)
            false -> StoryPublishResult.Failed(StoryPublishFailure.Delivery)
            null -> StoryPublishResult.Failed(StoryPublishFailure.Invalid)
        }
    }

    private sealed interface Built {
        data class Ready(
            val story: Content.Story,
        ) : Built

        data class Refused(
            val reason: StoryPublishFailure,
        ) : Built
    }

    private suspend fun build(publication: StoryPublication): Built {
        val draft = publication.draft
        val link = draft.linkUrl?.trim()
        if (link != null && StoryComposeRules.linkError(link) != null) return Built.Refused(StoryPublishFailure.Invalid)
        val timestamp = maxOf(clock(), lastTimestamp + 1).also { lastTimestamp = it }
        val pointer = publication.upload?.upload(timestamp)
        val groupId = (publication.audience as? Audience.Group)?.id
        return if (draft is StoryDraft.Media && pointer == null) {
            Built.Refused(StoryPublishFailure.Upload)
        } else {
            Built.Ready(document(draft, timestamp, pointer, link, groupId))
        }
    }

    /** The story document for [draft]: a text face or the uploaded [pointer], never both. */
    private fun document(
        draft: StoryDraft,
        timestamp: Long,
        pointer: AttachmentPointer?,
        link: String?,
        groupId: String?,
    ): Content.Story = when (draft) {
        is StoryDraft.Text ->
            Content.Story(
                timestamp,
                text = StoryText(draft.body.trim(), draft.background, draft.font),
                linkUrl = link,
                groupId = groupId,
            )
        is StoryDraft.Media ->
            Content.Story(
                timestamp,
                attachment = pointer,
                caption = draft.caption?.trim()?.takeIf { it.isNotEmpty() },
                linkUrl = link,
                groupId = groupId,
            )
    }

    /** True when every recipient is reached, false when one is missing, null when the audience cannot be resolved. */
    private suspend fun fanOut(
        publication: StoryPublication,
        story: Content.Story,
        conversations: List<ConversationRow>,
    ): Boolean? {
        val audience = publication.audience
        val list = (audience as? Audience.CustomList)?.let { lists.list(it.id) ?: return null }
        val peers = StoryAudience.directPeers(audience, selfAci, conversations, list)
        for (peer in peers) {
            if (peer in publication.reached) continue
            // A peer blocked since the audience was read is not a failure: it must simply not receive the story.
            val result = hop.run { sender.send(peer, story, story.timestamp) }
            if (result == SendResult.Sent || result == SendResult.Blocked) publication.reached.add(peer)
        }
        return peers.all { it in publication.reached }
    }

    private companion object {
        const val TAG = "story_publisher"
    }
}
