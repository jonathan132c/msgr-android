package app.msgr.core.stories

import app.msgr.core.content.Content
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.Party
import app.msgr.core.registration.HttpMethod
import java.io.File

/** One document a [RecordingSender] handed on: to whom, and what. */
data class SentDocument(
    val peerAci: String,
    val content: Content,
)

/** A [ContentSender] that records every document before handing it to the real [inner] sender. */
class RecordingSender(
    private val inner: ContentSender,
) : ContentSender {
    val sent = mutableListOf<SentDocument>()

    override fun send(
        peerAci: String,
        content: Content,
        timestamp: Long,
    ) = inner.send(peerAci, content, timestamp).also { sent += SentDocument(peerAci, content) }
}

/**
 * MSGR-23.5-ANDROID's shared fixture: Mara's text story "First tomatoes of the year. Bring a bag Saturday." (the
 * design's story), the sender's [StoryReplies] over a recording sender and its own Outbox, and readers for what the
 * relay saw and the iOS vectors in docs/content-schema.md.
 */
object StoryReplyFixture {
    const val ME = "00000000-0000-4000-8000-0000000000a1"
    const val MARA = "00000000-0000-4000-8000-0000000000b2"
    const val STORY_AT = 1_767_303_000_000L
    const val STORY_BODY = "First tomatoes of the year. Bring a bag Saturday."

    /** Mara's story as [receivedAt] by a device. */
    fun maraStory(
        groupId: String? = null,
        receivedAt: Long = STORY_AT,
    ) = StoredStory(
        authorAci = MARA,
        timestamp = STORY_AT,
        groupId = groupId,
        text = StoryText(STORY_BODY, "#3E6B14", StoryFont.Display),
        receivedAt = receivedAt,
    )

    /** [party]'s story replies, sending through [recorder] (its own Outbox, so attempts are recorded too). */
    fun replies(
        party: Party,
        recorder: RecordingSender,
        clock: () -> Long,
    ): Pair<StoryReplies, Outbox> {
        val outbox = Outbox(party.messages, recorder, party.aci, clock, party.screenshots)
        return StoryReplies(party.messages, outbox, recorder, party.stories, party.aci, clock, party.logger) to outbox
    }

    /** Every PUT /messages path [caller] sent after the first [baseline] relay calls. */
    fun messagePuts(
        relay: FakeRelay,
        caller: String,
        baseline: Int,
    ): List<String> = relay.calls
        .drop(baseline)
        .filter { it.callerAci == caller && it.method == HttpMethod.PUT && it.path.startsWith("/messages/") }
        .map { it.path }

    /** The fenced JSON line of [name] in docs/content-schema.md (the iOS producer bytes). */
    fun vector(name: String): String {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val fence = Regex("```json vector=$name [^\\n]*\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
        return checkNotNull(fence.find(File(path).readText(Charsets.UTF_8))) { "no vector $name" }.groupValues[1]
    }
}
