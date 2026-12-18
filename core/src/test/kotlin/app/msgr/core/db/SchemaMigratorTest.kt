package app.msgr.core.db

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SchemaMigratorTest {
    /** Records every statement and keeps schema_version in memory; no SQL engine involved. */
    private class FakeSql(
        startVersion: Int = 0,
    ) : SqlExecutor {
        val statements = mutableListOf<String>()
        val versions = (1..startVersion).toMutableList()
        var transactions = 0

        override fun execSQL(
            sql: String,
            args: Array<out Any?>,
        ) {
            statements += sql
            if (sql.startsWith("INSERT INTO schema_version")) versions += args[0] as Int
        }

        override fun queryLong(sql: String): Long? {
            statements += sql
            return versions.maxOrNull()?.toLong()
        }

        override fun <T> inTransaction(block: () -> T): T {
            transactions++
            return block()
        }
    }

    private fun migration(version: Int) = Migration(version) { it.execSQL("-- migration $version") }

    @Test
    fun `migration 0002 without 0001 refuses to open and names the gap`() {
        val db = FakeSql()

        val error = assertThrows<SchemaMigrationException> { SchemaMigrator(listOf(migration(2))).migrate(db) }

        assertTrue(error.message.orEmpty().contains("missing 0001"), "message did not name the gap: ${error.message}")
        assertEquals(emptyList<String>(), db.statements, "the database was touched before refusing: ${db.statements}")
    }

    @Test
    fun `a gap in the middle is named too`() {
        val error = assertThrows<SchemaMigrationException> { SchemaMigrator(listOf(migration(1), migration(3))) }

        assertTrue(error.message.orEmpty().contains("missing 0002"), "message did not name the gap: ${error.message}")
    }

    @Test
    fun `duplicate migration numbers refuse to open`() {
        val error = assertThrows<SchemaMigrationException> { SchemaMigrator(listOf(migration(1), migration(1))) }

        assertTrue(error.message.orEmpty().contains("duplicate"), "duplicate not reported: ${error.message}")
    }

    @Test
    fun `a fresh database runs every migration in order, each in its own transaction`() {
        val db = FakeSql()

        val version = SchemaMigrator(listOf(migration(2), migration(1))).migrate(db)

        assertEquals(2, version, "final version $version")
        assertEquals(listOf(1, 2), db.versions, "recorded versions ${db.versions}")
        assertEquals(2, db.transactions, "transactions ${db.transactions}")
        val applied = db.statements.filter { it.startsWith("-- migration") }
        assertEquals(listOf("-- migration 1", "-- migration 2"), applied, "applied $applied")
    }

    @Test
    fun `an up-to-date database runs nothing`() {
        val db = FakeSql(startVersion = 1)

        SchemaMigrator(listOf(migration(1))).migrate(db)

        assertEquals(0, db.transactions, "ran ${db.transactions} migrations on an up-to-date database")
    }

    @Test
    fun `a database ahead of the code refuses to open, forward-only`() {
        val error = assertThrows<SchemaMigrationException> { SchemaMigrator(listOf(migration(1))).migrate(FakeSql(2)) }

        assertTrue(error.message.orEmpty().contains("0002"), "message did not name the version: ${error.message}")
    }

    @Test
    fun `the shipped migration list is contiguous and creates every shipped table`() {
        val db = FakeSql()
        val tables = mutableListOf<String>()
        val recording =
            object : SqlExecutor by db {
                override fun execSQL(
                    sql: String,
                    args: Array<out Any?>,
                ) {
                    Regex("""CREATE TABLE (\w+) \(""").find(sql)?.let { tables += it.groupValues[1] }
                    db.execSQL(sql, args)
                }
            }

        SchemaMigrator(MsgrMigrations.ALL).migrate(recording)

        val expected =
            listOf("identities", "sessions", "prekeys", "signed_prekeys", "kyber_prekeys", "sender_keys", "key_meta") +
                listOf("conversations", "folders") +
                listOf("settings") +
                listOf("messages", "outbox") +
                listOf("processed_envelopes") +
                listOf("attachments") +
                listOf("profile_self", "contacts") +
                listOf("reactions", "message_edits", "pins", "reports") +
                listOf("backup_media") +
                listOf("groups", "group_members") +
                listOf("message_link_previews") +
                listOf("nicknames") +
                listOf("stories") +
                listOf("message_story_quotes") +
                listOf("conversation_backgrounds") +
                listOf("group_distributions", "group_disbands_pending") +
                listOf("screenshot_requirements", "screenshot_lock_reports", "screenshot_lock_sent") +
                listOf("story_lists")
        assertEquals(expected, tables, "migrations 0001..0025 created $tables")
    }
}
