package app.msgr.core.db

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MsgrMigrationsTest {
    /** Records statements only; migrations 0002 and 0003 need no reads. */
    private class RecordingSql : SqlExecutor {
        val statements = mutableListOf<String>()

        override fun execSQL(
            sql: String,
            args: Array<out Any?>,
        ) {
            statements += sql
        }

        override fun queryLong(sql: String): Long? = null

        override fun <T> inTransaction(block: () -> T): T = block()
    }

    private fun run0002(): List<String> = RecordingSql().also { MsgrMigrations.CONVERSATIONS.apply(it) }.statements

    @Test
    fun `0002 is the second migration`() {
        val second = MsgrMigrations.ALL[1]

        assertEquals(MsgrMigrations.CONVERSATIONS, second, "second migration $second")
        assertEquals(2, second.version, "0002's version")
    }

    @Test
    fun `0003 is the third migration and ALL stays contiguous`() {
        val versions = MsgrMigrations.ALL.map { it.version }

        assertEquals(listOf(1, 2, 3), versions, "shipped versions $versions")
        val last = MsgrMigrations.ALL.last()
        assertEquals(MsgrMigrations.SETTINGS, last, "last migration $last")
        assertEquals(3, SchemaMigrator(MsgrMigrations.ALL).latestVersion, "latest version")
    }

    @Test
    fun `0003 creates settings(key TEXT PRIMARY KEY, value TEXT) and seeds no rows`() {
        val statements = RecordingSql().also { MsgrMigrations.SETTINGS.apply(it) }.statements

        assertEquals(
            listOf("CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT)"),
            statements,
            "0003 ran $statements",
        )
    }

    @Test
    fun `0002 creates conversations with every chat-list column and the kind check`() {
        val create = run0002().single { it.startsWith("CREATE TABLE conversations") }
        val columns =
            listOf(
                "id TEXT PRIMARY KEY",
                "kind TEXT NOT NULL CHECK(kind IN ('direct','group','self'))",
                "peer_aci TEXT",
                "title TEXT",
                "pinned INT",
                "folder TEXT",
                "muted INT",
                "request INT",
                "unread_count INT",
                "preview_kind TEXT",
                "preview_text TEXT",
                "preview_meta TEXT",
                "last_message_at INT",
                "draft TEXT",
            )

        columns.forEach { column -> assertTrue(create.contains(column), "conversations lacks '$column': $create") }
    }

    @Test
    fun `0002 creates folders seeded with Work then Family`() {
        val statements = run0002()

        assertTrue(
            statements.any { it == "CREATE TABLE folders (name TEXT PRIMARY KEY, position INT NOT NULL)" },
            "no folders table in $statements",
        )
        val seeds = statements.filter { it.startsWith("INSERT INTO folders") }
        assertEquals(
            listOf(
                "INSERT INTO folders (name, position) VALUES ('Work', 0)",
                "INSERT INTO folders (name, position) VALUES ('Family', 1)",
            ),
            seeds,
            "folder seeds $seeds",
        )
    }
}
