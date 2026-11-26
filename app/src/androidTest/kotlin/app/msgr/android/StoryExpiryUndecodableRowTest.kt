package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.StoryDao
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.StoryQuoteExcerpts
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryExpiry
import app.msgr.core.stories.StoryRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * MSGR-11.157-ANDROID: a due story row that StoryDao.read() cannot decode — one this build never wrote, seeded here by
 * raw SQL past StoryDao (the table's only production writer) — is still deleted by the expiry's WHERE clause, so
 * nextExpiry() stops returning its past time and StoryExpiryRunner's loop has no reason to run another pass at once.
 * Decodable due stories are still expired and handed to the file sweep as before. Instrumented because only the
 * SQLCipher store can hold a row that does not decode (InMemoryStoryStore keeps typed values), over a throwaway
 * database opened with SqlStoryStoreContractTest's recipe.
 */
@RunWith(AndroidJUnit4::class)
class StoryExpiryUndecodableRowTest {
    private val name = "stories-undecodable-${UUID.randomUUID()}.db"
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var dao: StoryDao

    @Before
    fun open() {
        db = MsgrDb.openEncrypted(targetContext(), name, ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes))
        dao = StoryDao(db)
    }

    @After
    fun delete() {
        db.close()
        targetContext().deleteDatabase(name)
    }

    @Test
    fun expiryDeletesDueRowsThatDoNotDecode() {
        seedUndecodable(timestamp = T + 1, body = null, font = null, expiresAt = T + 5) // no text, no attachment
        seedUndecodable(timestamp = T + 2, body = "Rally", font = "comic", expiresAt = T + 6) // unknown font
        check(dao.insert(FUTURE)) { "the future story was refused" }
        val swept = mutableListOf<StoredStory>()

        val next = StoryExpiry(dao, NO_QUOTES, { NOW }, { swept += it }).runOnce()

        assertEquals("due rows left by the WHERE clause", 0L, dueRows())
        assertEquals("next expiry after the pass", FUTURE.expiresAt, next)
        assertEquals("nextExpiry()", FUTURE.expiresAt, dao.nextExpiry())
        assertEquals("rows handed to the file sweep", emptyList<StoredStory>(), swept)
        assertEquals("stories left", listOf(FUTURE), dao.all())
    }

    @Test
    fun decodableDueStoriesStillExpireBesideAnUndecodableOne() {
        seedUndecodable(timestamp = T + 1, body = null, font = null, expiresAt = T + 5)
        check(dao.insert(DUE)) { "the due story was refused" }
        check(dao.insert(FUTURE)) { "the future story was refused" }
        val swept = mutableListOf<StoredStory>()

        val next = StoryExpiry(dao, NO_QUOTES, { NOW }, { swept += it }).runOnce()

        assertEquals("rows handed to the file sweep", listOf(DUE), swept)
        assertEquals("due rows left by the WHERE clause", 0L, dueRows())
        assertEquals("next expiry after the pass", FUTURE.expiresAt, next)
        assertEquals("stories left", listOf(FUTURE), dao.all())
    }

    @Test
    fun deleteAllRemovesRowsThatDoNotDecode() {
        seedUndecodable(timestamp = T + 1, body = null, font = null, expiresAt = NOW + 1_000)

        val gone = dao.deleteAll()

        assertEquals("decoded rows returned", emptyList<StoredStory>(), gone)
        assertEquals("rows left", 0L, count("SELECT COUNT(*) FROM stories"))
        assertEquals("nextExpiry() of an emptied table", null, dao.nextExpiry())
    }

    /** One row read() refuses: [body] null with no attachment, or a [font] outside StoryFont's wire values. */
    private fun seedUndecodable(
        timestamp: Long,
        body: String?,
        font: String?,
        expiresAt: Long,
    ) {
        db.execSQL(
            "INSERT INTO stories (author_aci, timestamp, body, background, font, attachment_json, received_at, " +
                "expires_at, viewed) VALUES (?, ?, ?, ?, ?, NULL, ?, ?, 0)",
            arrayOf<Any?>(OTHER, timestamp, body, BACKGROUND, font, timestamp, expiresAt),
        )
    }

    private fun dueRows(): Long = count("SELECT COUNT(*) FROM stories WHERE expires_at <= $NOW")

    private fun count(query: String): Long = db.query(query).use {
        it.moveToFirst()
        it.getLong(0)
    }

    private companion object {
        const val KEY_BYTES = 32
        const val AUTHOR = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
        const val OTHER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val BACKGROUND = "#3E6B14"
        const val T = 1_767_225_600_000L
        const val NOW = T + 2 * StoryRules.LIFETIME_MS

        /** This throwaway database holds no message_story_quotes rows (MSGR-23.5's scrub is not under test here). */
        val NO_QUOTES = StoryQuoteExcerpts { 0 }

        /** A decodable story already expired at [NOW]. */
        val DUE =
            StoredStory(
                authorAci = AUTHOR,
                timestamp = T + 10,
                text = StoryText("Rally at noon", BACKGROUND, StoryFont.Display),
                receivedAt = T + 10,
            )

        /** A decodable story still live at [NOW]. */
        val FUTURE =
            StoredStory(
                authorAci = AUTHOR,
                timestamp = NOW - 60_000,
                text = StoryText("Still here", BACKGROUND, StoryFont.Body),
                receivedAt = NOW - 60_000,
            )
    }
}
