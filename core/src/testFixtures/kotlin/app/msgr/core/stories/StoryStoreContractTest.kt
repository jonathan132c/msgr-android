package app.msgr.core.stories

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import org.junit.jupiter.api.Test

/**
 * The story-store CONTRACT (MSGR-23.2-ANDROID): what any [StoryStore] must keep for the receive gate, the Stories tab
 * and expiry to agree — every field read back as written (an attachment story's pointer included), (author_aci,
 * timestamp) refused twice, the timer deletion at expiresAt exactly (kept one millisecond before), the explicit
 * deleteAll, and the soonest expiry. :core runs it against [InMemoryStoryStore]; :app's androidTest runs the SAME
 * methods against StoryDao over msgr.db from a JUnit 4 subclass that re-annotates each override — shaped like
 * NicknameStoreContractTest. A JUnit 4 subclass must re-annotate every NEW method here.
 */
abstract class StoryStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): StoryStore

    @Test
    open fun everyFieldReadsBackAsWritten() {
        val store = newStore()

        check(store.insert(TEXT_STORY)) { "the text story was refused" }
        check(store.insert(PHOTO_STORY)) { "the photo story was refused" }

        val all = store.all()
        check(all == listOf(PHOTO_STORY, TEXT_STORY)) { "read back (newest first) $all" }
    }

    @Test
    open fun aRepeatedAuthorAndTimestampIsRefused() {
        val store = newStore().also { it.insert(TEXT_STORY) }

        val again = store.insert(TEXT_STORY.copy(caption = "changed"))

        check(!again) { "a duplicate (author_aci, timestamp) was stored" }
        check(store.all() == listOf(TEXT_STORY)) { "after the duplicate ${store.all()}" }
        check(store.insert(TEXT_STORY.copy(authorAci = OTHER))) { "another author's same timestamp was refused" }
    }

    @Test
    open fun markViewedSetsOnlyThatStory() {
        val store = newStore().also { it.insert(TEXT_STORY) }.also { it.insert(PHOTO_STORY) }

        store.markViewed(AUTHOR, T)

        val viewed = store.all().associate { it.timestamp to it.viewed }
        check(viewed == mapOf(T to true, T + 60_000 to false)) { "viewed flags $viewed" }
    }

    /** Viewer compatibility: idempotent, key-isolated and metadata-preserving; never revives a deleted row. */
    @Test
    open fun viewedIsIdempotentIsolatedAndNeverRevivesMissingRows() {
        val store = newStore()
        store.insert(TEXT_STORY)
        store.insert(TEXT_STORY.copy(authorAci = OTHER))
        store.insert(PHOTO_STORY)
        repeat(2) { store.markViewed(AUTHOR, T) }
        check(store.all().first { it.authorAci == AUTHOR && it.timestamp == T } == TEXT_STORY.copy(viewed = true)) {
            "viewing changed metadata: ${store.all()}"
        }
        check(store.all().first { it.authorAci == OTHER } == TEXT_STORY.copy(authorAci = OTHER)) {
            "viewing changed another author's same-timestamp story"
        }
        check(store.all().first { it.timestamp == PHOTO_STORY.timestamp } == PHOTO_STORY) {
            "viewing changed the attachment's pointer/metadata"
        }
        store.delete(AUTHOR, T)
        store.markViewed(AUTHOR, T)
        check(store.all().none { it.authorAci == AUTHOR && it.timestamp == T }) { "viewing revived a missing story" }
    }

    @Test
    open fun expiryDeletesAtExpiresAtNotBefore() {
        val store = newStore().also { it.insert(TEXT_STORY) }.also { it.insert(PHOTO_STORY) }

        val early = store.deleteExpired(TEXT_STORY.expiresAt - 1)
        check(early.isEmpty()) { "deleted before its expiresAt: $early" }
        check(store.all().size == 2) { "after the early pass ${store.all()}" }

        val due = store.deleteExpired(TEXT_STORY.expiresAt)

        check(due == listOf(TEXT_STORY)) { "deleted at expiresAt $due" }
        check(store.all() == listOf(PHOTO_STORY)) { "left ${store.all()}" }
        check(store.nextExpiry() == PHOTO_STORY.expiresAt) { "next expiry ${store.nextExpiry()}" }
    }

    @Test
    open fun deleteAllEmptiesTheTableAndReturnsEveryRow() {
        val store = newStore().also { it.insert(TEXT_STORY) }.also { it.insert(PHOTO_STORY) }

        val gone = store.deleteAll()

        check(gone.toSet() == setOf(TEXT_STORY, PHOTO_STORY)) { "deleted $gone" }
        check(store.all().isEmpty()) { "left ${store.all()}" }
        check(store.nextExpiry() == null) { "next expiry of an empty store ${store.nextExpiry()}" }
    }

    /** MSGR-11.156-ANDROID: the receive gate's take-back removes exactly the one (author_aci, timestamp) row. */
    @Test
    open fun deleteRemovesOnlyThatStory() {
        val store = newStore().also { it.insert(TEXT_STORY) }.also { it.insert(PHOTO_STORY) }
        store.insert(TEXT_STORY.copy(authorAci = OTHER))

        val deleted = store.delete(AUTHOR, T)
        val again = store.delete(AUTHOR, T)

        check(deleted) { "the stored story was not deleted" }
        check(!again) { "a second delete of the same story reported a row" }
        val left = store.all().map { it.authorAci to it.timestamp }
        check(left == listOf(AUTHOR to T + 60_000, OTHER to T)) { "left $left" }
    }

    /** The story-media gate's keyed read: exactly the one (author_aci, timestamp) row, every field, or null. */
    @Test
    open fun findReadsOnlyThatStory() {
        val store = newStore().also { it.insert(TEXT_STORY) }.also { it.insert(PHOTO_STORY) }
        store.insert(TEXT_STORY.copy(authorAci = OTHER, caption = "other"))

        check(store.find(AUTHOR, T + 60_000) == PHOTO_STORY) { "found ${store.find(AUTHOR, T + 60_000)}" }
        check(store.find(OTHER, T)?.caption == "other") { "found ${store.find(OTHER, T)}" }
        check(store.find(AUTHOR, T + 1) == null) { "found a missing timestamp" }
        store.delete(AUTHOR, T)
        check(store.find(AUTHOR, T) == null) { "found a deleted story" }
    }

    /** Fixtures shared with the :app subclass. */
    companion object {
        const val AUTHOR = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
        const val OTHER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val T = 1_767_225_600_000L

        /** A text story with a caption and link, received five minutes after it was posted. */
        val TEXT_STORY =
            StoredStory(
                authorAci = AUTHOR,
                timestamp = T,
                text = StoryText("Rally at noon", "#3E6B14", StoryFont.Display),
                caption = "See you there",
                linkUrl = "https://example.org/rally",
                receivedAt = T + 300_000,
            )

        /** A group photo story: its pointer only. */
        val PHOTO_STORY =
            StoredStory(
                authorAci = AUTHOR,
                timestamp = T + 60_000,
                groupId = GROUP,
                attachment =
                AttachmentPointer(
                    attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
                    key = ByteArray(32) { 0x11 },
                    nonce = ByteArray(12) { 0x22 },
                    digest = ByteArray(32) { 0x33 },
                    size = 48_213,
                    contentType = "image/jpeg",
                    width = 1080,
                    height = 1920,
                ),
                receivedAt = T + 120_000,
                viewed = false,
            )
    }
}
