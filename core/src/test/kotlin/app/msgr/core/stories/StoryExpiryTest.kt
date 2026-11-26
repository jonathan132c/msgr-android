package app.msgr.core.stories

import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.InMemoryMessageStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-23.2-ANDROID AC2 on a pinned clock: TIMER expiry — the clock crossing one of Mara's stories' expiresAt —
 * deletes that row (kept one millisecond before, gone at expiresAt), sweeps its files, and Mara's meta then reads
 * "2 updates · …". The explicit deletion (the Stories switch off, [StoryExpiry.clear]) is a different path, asserted
 * on its own below.
 */
class StoryExpiryTest {
    private var now = T0
    private val store = InMemoryStoryStore()
    private val swept = mutableListOf<StoredStory>()
    private val expiry = StoryExpiry(store, InMemoryMessageStore(), { now }, { swept += it })

    private fun maraMeta(): String {
        val row = StoryFormat.sections(store.all(), now, { "Mara Okafor" }, { "group" }).fresh.single()
        return StoryFormat.meta(row, now)
    }

    @Test
    fun `the clock passing 24 h after one of Mara's stories deletes it and her meta reads 2 updates`() {
        val oldest = story(T0 - 5 * HOUR)
        listOf(oldest, story(T0 - 3 * HOUR), story(T0 - 2 * HOUR)).forEach { check(store.insert(it)) }
        assertEquals("3 updates · 2 h ago", maraMeta(), "before")

        now = oldest.expiresAt - 1
        val stillDue = expiry.runOnce()
        assertEquals(3, store.all().size, "one millisecond before expiresAt: ${store.all()}")
        assertEquals(oldest.expiresAt, stillDue, "next due before the boundary")

        now = oldest.expiresAt
        val next = expiry.runOnce()

        assertEquals(listOf(T0 - 3 * HOUR, T0 - 2 * HOUR).sorted(), store.all().map { it.timestamp }.sorted(), "left")
        assertEquals(listOf(oldest), swept, "the deleted row's files were swept")
        assertEquals(T0 - 3 * HOUR + StoryRules.LIFETIME_MS, next, "next due")
        assertEquals(true, maraMeta().startsWith("2 updates · "), "Mara's meta after expiry: ${maraMeta()}")
    }

    @Test
    fun `a backdated timestamp shortens life and a future-dated one is clamped to the arrival`() {
        val backdated = StoredStory(MARA, T0 - 10 * HOUR, text = TEXT, receivedAt = T0)
        val future = StoredStory(MARA, T0 + 10 * HOUR, text = TEXT, receivedAt = T0)

        assertEquals(T0 + 14 * HOUR, backdated.expiresAt, "backdated: timestamp + 24 h")
        assertEquals(T0 + 24 * HOUR, future.expiresAt, "future-dated: received + 24 h")
    }

    @Test
    fun `clearing deletes every story whatever its age, which the timer never does`() {
        store.insert(story(T0 - HOUR))
        store.insert(story(T0 - 2 * HOUR))

        assertEquals(T0 - 2 * HOUR + StoryRules.LIFETIME_MS, expiry.runOnce(), "timer pass: nothing due yet")
        assertEquals(2, store.all().size, "the timer pass deleted a live story")

        expiry.clear()

        assertEquals(emptyList<StoredStory>(), store.all(), "after clear")
        assertEquals(2, swept.size, "clear swept both rows' files")
        assertEquals(null, expiry.runOnce(), "nothing left to expire")
    }

    private fun story(timestamp: Long) = StoredStory(MARA, timestamp, text = TEXT, receivedAt = timestamp)

    private companion object {
        const val HOUR = 3_600_000L
        const val T0 = 1_767_225_600_000L
        const val MARA = "00000000-0000-4000-8000-0000000000a1"
        val TEXT = StoryText("x", "#6B3FA0", StoryFont.Mono)
    }
}
