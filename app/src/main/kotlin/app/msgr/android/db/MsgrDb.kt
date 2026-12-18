package app.msgr.android.db

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.msgr.android.device.AppearanceMirror
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.core.db.MsgrMigrations
import app.msgr.core.db.SchemaMigrator
import app.msgr.core.db.SqlExecutor
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * msgr.db, the app's ONE local database (MSGR-3.3-ANDROID): SQLCipher-encrypted with a key that exists on disk only
 * wrapped by the Android Keystore ([DbKey]), migrated forward-only by :core's [SchemaMigrator], and home of the
 * libsignal protocol stores ([SqlCipherProtocolStore]), the chat list ([ConversationDao]), the user's settings
 * ([SettingsDao], MSGR-3.8-ANDROID) and profiles ([ProfileDao], MSGR-2.8-ANDROID).
 *
 * One process-wide instance. Every store access goes through [withStore], which runs on [dispatcher] — a single
 * thread's worth of Dispatchers.IO — so there is exactly one writer and a store's read-modify-write sequences
 * (e.g. TOFU's check-then-save) never interleave.
 */
class MsgrDb private constructor(
    // Holds the credential store, never a Context: the instance lives in a static field (lint StaticFieldLeak).
    private val credentials: DeviceCredentialStore,
    private val sql: SupportSQLiteDatabase,
) {
    /**
     * Runs [block] against the protocol store on the single-writer [dispatcher]. Any identity material that
     * registration left in the device-credential preferences is moved into key_meta first.
     */
    suspend fun <T> withStore(block: (SqlCipherProtocolStore) -> T): T = withContext(dispatcher) {
        adoptIdentity(credentials, sql)
        block(SqlCipherProtocolStore(sql))
    }

    /**
     * The chat list's tables (MSGR-3.5-ANDROID). Its calls hop onto the same single-writer [dispatcher] as
     * [withStore], and it is the only writer of conversations/folders so its change Flow never misses a write.
     */
    val conversations: ConversationDao = ConversationDao(sql)

    /**
     * The messages and outbox tables (MSGR-3.6-ANDROID) as :core's MessageStore: blocking, so every call runs on
     * [dispatcher] (Messaging wraps it with dbHopping); its conversation changes go through [conversations].
     */
    val messages: MessageDao = MessageDao(sql, conversations)

    /**
     * The settings table (MSGR-3.8-ANDROID), the only writer of it; same single-writer [dispatcher] as the rest.
     * Most callers want [privacy], the typed view over it.
     */
    val settings: SettingsDao = SettingsDao(sql).also { conversations.putSetting = it::putNow }

    internal val conversationDeletion = ConversationDeletion(sql, conversations, messages, settings)

    /**
     * The groups and roster tables (MSGR-6.2-ANDROID) as :core's GroupStore: blocking, on [dispatcher] like
     * [messages]; a group's conversation goes through [conversations], and a disbanded group's rows are deleted
     * through [messages] (MSGR-33.13-ANDROID), so each table keeps its one writer.
     */
    val groups: GroupDao = GroupDao(sql, conversations, messages, settings)

    /** The typed privacy settings (app lock, block screenshots, receipts, ...) over [settings]. */
    val privacy: Settings = Settings(settings)

    /**
     * The profile tables (MSGR-2.8-ANDROID): this account's profile key and profile, and every known contact's. Its
     * contact titles feed new direct conversations, and a changed one retitles the conversation via [conversations].
     */
    val profiles: ProfileDao =
        ProfileDao(sql, conversations).also { dao ->
            conversations.titleFor = dao::titleNow
            conversations.archiveTitleFor = dao::archiveTitleNow
        }

    /**
     * The private nicknames (MSGR-18.4-ANDROID): the nicknames table's only writer; an applied change retitles the
     * peer's direct conversation through [profiles], which reads the nickname with the contact.
     */
    val nicknames: SqlNicknameStore = SqlNicknameStore(sql, profiles)

    /**
     * Screenshot privacy (MSGR-33.9-ANDROID): both people's requirements per direct chat, the lock state each of the
     * peer's devices reported and the one this device last sent — the screenshot_* tables' only writer.
     */
    val screenshots: SqlScreenshotPolicyStore = SqlScreenshotPolicyStore(sql)

    /** The received stories (MSGR-23.2-ANDROID): the stories table's only writer, on [dispatcher] like the rest. */
    val stories: StoryDao = StoryDao(sql)

    /** The custom story lists (MSGR-23.8-ANDROID): the story_lists table's only writer, on [dispatcher]. */
    val storyLists: StoryListDao = StoryListDao(sql)

    /**
     * Each conversation's chat background (MSGR-29.1-ANDROID): the conversation_backgrounds table's only writer; a
     * deleted conversation's row goes in [conversations]' delete transaction.
     */
    val backgrounds: SqlChatBackgroundStore =
        SqlChatBackgroundStore(sql).also { store -> conversations.dropBackground = { store.removeNow(it) } }

    /** The single instance, the single-writer dispatcher, and the encrypted-open recipe tests reuse. */
    companion object {
        /** File name under the app's databases/ directory. */
        const val NAME = "msgr.db"

        /** The one dispatcher every protocol-store call runs on: Dispatchers.IO limited to one thread at a time. */
        // detekt InjectDispatcher: this IS the injection point — MSGR-3.3-ANDROID names exactly this one dispatcher,
        // and every store caller is handed it rather than choosing its own.
        @Suppress("InjectDispatcher")
        val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

        private const val TAG = "msgr.db"
        private const val HEX = "0123456789abcdef"
        private const val NIBBLE_BITS = 4
        private const val NIBBLE_MASK = 0x0f

        @Volatile
        private var instance: MsgrDb? = null

        @Volatile
        private var nativeLoaded = false

        /**
         * Returns the database, opening (and on first use creating, keying and migrating) it. Blocking — call it
         * from [dispatcher] or another background thread, never the main thread.
         */
        fun get(context: Context): MsgrDb = instance ?: synchronized(this) {
            instance ?: open(context.applicationContext).also { instance = it }
        }

        /** Opens msgr.db on [dispatcher] and moves the identity into key_meta: production's first open. */
        suspend fun warm(context: Context) {
            withContext(dispatcher) {
                val db = get(context)
                adoptIdentity(DeviceCredentialStore.get(context), db.sql)
            }
        }

        /**
         * Opens (creating if needed) the SQLCipher database [name] keyed with the 32-byte [rawKey], applies the
         * per-connection pragmas and every migration. Production opens only [NAME]; tests open throwaway names.
         */
        fun openEncrypted(
            context: Context,
            name: String,
            rawKey: ByteArray,
        ): SupportSQLiteDatabase {
            loadNative()
            // SQLCipher's raw-key form x'<64 hex>': the key is already 256 random bits, so no PBKDF2 pass is needed.
            // The helper keeps this array to re-key any connection it opens later, so it is not zeroed here.
            val password = rawKeyLiteral(rawKey)
            val config =
                SupportSQLiteOpenHelper.Configuration
                    .builder(context)
                    .name(name)
                    .callback(NoOpCallback)
                    .build()
            val db = SupportOpenHelperFactory(password, PragmaHook, false).create(config).writableDatabase
            SchemaMigrator(MsgrMigrations.ALL).migrate(SupportSqlExecutor(db))
            return db
        }

        /** Closes and DELETES msgr.db, its wrapped key and the Keystore wrapping key: a true first open follows. */
        @VisibleForTesting
        fun deleteForTest(context: Context) {
            synchronized(this) {
                instance?.sql?.close()
                instance = null
                context.applicationContext.deleteDatabase(NAME)
                DeviceCredentialStore.get(context).removeWrappedDbKey()
                DbKey.deleteWrappingKey()
                // MSGR-25.2-ANDROID: the appearance row's synchronous copy goes with the database it mirrors.
                AppearanceMirror.clearForTest(context)
            }
        }

        /** Drops the open instance (closing it) so the next [get] opens msgr.db afresh, as a new process would. */
        @VisibleForTesting
        fun closeForTest() {
            synchronized(this) {
                instance?.sql?.close()
                instance = null
            }
        }

        private fun open(app: Context): MsgrDb {
            val credentials = DeviceCredentialStore.get(app)
            if (credentials.wrappedDbKey() == null && app.getDatabasePath(NAME).exists()) {
                // The key is gone (wrapped copy lost), so nobody can ever read this file again; start a new one
                // rather than fail every launch. Loud in the log, never silent.
                MsgrLogger.warn(TAG, "db_key_missing_reset")
                app.deleteDatabase(NAME)
            }
            val key = DbKey.unwrap(credentials)
            val sql =
                try {
                    openEncrypted(app, NAME, key)
                } finally {
                    key.fill(0)
                }
            adoptIdentity(credentials, sql)
            // MSGR-2.8-ANDROID: the profile key is generated at the first open, which follows registration storing the
            // credential, and lands in SQLCipher; INSERT OR IGNORE keeps it stable across every later open.
            return MsgrDb(credentials, sql).also { it.profiles.ensureSelfKeyNow() }
        }

        /**
         * Moves the identity key pair + registration id from the preferences into key_meta (verbatim bytes, not
         * parsed), then removes them from the preferences. Idempotent: the DB write commits before the removal,
         * so a crash in between only means the move runs again.
         */
        private fun adoptIdentity(
            credentials: DeviceCredentialStore,
            sql: SupportSQLiteDatabase,
        ) {
            val identityKeyPair = credentials.identityKeyPair() ?: return
            val registrationId = credentials.registrationId() ?: return
            sql.beginTransaction()
            try {
                SqlCipherProtocolStore.seedIdentity(sql, identityKeyPair, registrationId)
                sql.setTransactionSuccessful()
            } finally {
                sql.endTransaction()
            }
            check(credentials.removeIdentityMaterial()) { "identity moved to msgr.db but not removed from prefs" }
        }

        private fun loadNative() {
            if (!nativeLoaded) {
                synchronized(this) {
                    if (!nativeLoaded) {
                        System.loadLibrary("sqlcipher")
                        nativeLoaded = true
                    }
                }
            }
        }

        private fun rawKeyLiteral(rawKey: ByteArray): ByteArray {
            val out = StringBuilder().append("x'")
            rawKey.forEach { byte ->
                val v = byte.toInt()
                out.append(HEX[(v shr NIBBLE_BITS) and NIBBLE_MASK]).append(HEX[v and NIBBLE_MASK])
            }
            return out.append('\'').toString().toByteArray(Charsets.US_ASCII)
        }
    }

    /** Pragmas applied to every connection SQLCipher opens. */
    private object PragmaHook : SQLiteDatabaseHook {
        override fun preKey(connection: SQLiteConnection) {
            // Wipe SQLCipher's freed/page memory so decrypted pages do not linger in the heap.
            connection.executeRaw("PRAGMA cipher_memory_security = ON", null, null)
        }

        override fun postKey(connection: SQLiteConnection) {
            // Overwrite deleted content (e.g. a consumed pre-key) instead of leaving it in free pages.
            connection.executeRaw("PRAGMA secure_delete = ON", null, null)
        }
    }

    /** The schema is owned by [SchemaMigrator]; SQLite's user_version callback does nothing. */
    private object NoOpCallback : SupportSQLiteOpenHelper.Callback(1) {
        override fun onCreate(db: SupportSQLiteDatabase) = Unit

        override fun onUpgrade(
            db: SupportSQLiteDatabase,
            oldVersion: Int,
            newVersion: Int,
        ) = Unit
    }

    /** :core's [SqlExecutor] seam over the SQLCipher database, so the migrator runs unchanged on the device. */
    private class SupportSqlExecutor(
        private val db: SupportSQLiteDatabase,
    ) : SqlExecutor {
        override fun execSQL(
            sql: String,
            args: Array<out Any?>,
        ) {
            if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args)
        }

        override fun queryLong(sql: String): Long? {
            val value = db.query(sql).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
            return value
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
}
