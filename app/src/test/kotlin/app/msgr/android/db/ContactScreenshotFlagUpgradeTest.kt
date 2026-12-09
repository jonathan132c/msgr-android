package app.msgr.android.db

import android.app.Application
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.msgr.core.db.MsgrMigrations
import app.msgr.core.db.SchemaMigrator
import app.msgr.core.db.SqlExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * MSGR-33.6-ANDROID on an UPGRADED install: a contacts row written at schema 22, before `screenshots_allowed`
 * existed, must read "no flag" after migration 0023 (a nullable column, never a default of allowed), and
 * ProfileDao's flag writes must announce exactly when something changed — the version bump every open screen's dot
 * follows. Plain SQLite under Robolectric: the migration's and the DAO's SQL are identical on SQLCipher
 * (ProfileDaoTest runs them there).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ContactScreenshotFlagUpgradeTest {
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var profiles: ProfileDao

    @Before
    fun openSchema22() {
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(RuntimeEnvironment.getApplication())
                .name(null)
                .callback(NoOpCallback)
                .build()
        db = FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
        SchemaMigrator(MsgrMigrations.ALL.filter { it.version <= 22 }).migrate(Executor(db))
        profiles = ProfileDao(db, ConversationDao(db))
    }

    @After
    fun closeDatabase() = db.close()

    private fun upgrade() = SchemaMigrator(MsgrMigrations.ALL).migrate(Executor(db))

    @Test
    fun `a contact held at schema 22 reads no flag after the upgrade and the column is a nullable integer`() {
        db.execSQL("INSERT INTO contacts (aci) VALUES (?)", arrayOf<Any?>(PEER))

        upgrade()

        assertEquals("the held contact's flag", null, profiles.contact(PEER)?.screenshotsAllowed)
        assertTrue("a held contact shows a dot", profiles.screenshotWarningsNow().isEmpty())
        val column =
            db.query("PRAGMA table_info(contacts)").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(Triple(cursor.getString(1), cursor.getString(2), cursor.getInt(3)))
                    }
                }.single { it.first == "screenshots_allowed" }
            }
        assertEquals("screenshots_allowed (name, type, notnull)", Triple("screenshots_allowed", "INTEGER", 0), column)
    }

    @Test
    fun `a flag write announces only when it changes something and clearing needs no row`() {
        upgrade()
        val start = profiles.writes.value

        profiles.setContactScreenshotsAllowed(PEER, null)
        assertEquals("a clear of a contact that was never stored", start, profiles.writes.value)
        assertEquals("no row was invented", null, profiles.contact(PEER))

        profiles.setContactScreenshotsAllowed(PEER, true)
        assertEquals("writes after true", start + 1, profiles.writes.value)
        assertEquals("the accounts with a dot", setOf(PEER), profiles.screenshotWarningsNow())

        profiles.setContactScreenshotsAllowed(PEER, true)
        assertEquals("the same value again", start + 1, profiles.writes.value)

        profiles.setContactScreenshotsAllowed(PEER, false)
        assertEquals("writes after false", start + 2, profiles.writes.value)
        assertEquals("false is stored as false", false, profiles.contact(PEER)?.screenshotsAllowed)
        assertTrue("false shows a dot", profiles.screenshotWarningsNow().isEmpty())

        profiles.setContactScreenshotsAllowed(PEER, null)
        assertEquals("writes after clearing", start + 3, profiles.writes.value)
        assertEquals("cleared is stored as null", null, profiles.contact(PEER)?.screenshotsAllowed)
    }

    /** msgr.db's migrator over the test database, as MsgrDb runs it. */
    private class Executor(
        private val db: SupportSQLiteDatabase,
    ) : SqlExecutor {
        override fun execSQL(
            sql: String,
            args: Array<out Any?>,
        ) {
            if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args)
        }

        override fun queryLong(sql: String): Long? = db.query(sql).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }

        override fun <T> inTransaction(block: () -> T): T {
            db.beginTransaction()
            try {
                return block().also { db.setTransactionSuccessful() }
            } finally {
                db.endTransaction()
            }
        }
    }

    private object NoOpCallback : SupportSQLiteOpenHelper.Callback(1) {
        override fun onCreate(db: SupportSQLiteDatabase) = Unit

        override fun onUpgrade(
            db: SupportSQLiteDatabase,
            oldVersion: Int,
            newVersion: Int,
        ) = Unit
    }

    private companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
