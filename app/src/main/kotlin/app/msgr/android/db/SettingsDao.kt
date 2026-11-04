package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * msgr.db's settings table (migration 0003, MSGR-3.8-ANDROID) as :core's [SettingsStorage], so the app's privacy
 * settings are SQLCipher-encrypted like every other row.
 *
 * Same shape as [ConversationDao]: every write runs on [MsgrDb.dispatcher] (the one writer) and then bumps
 * [version]; [values] re-queries on each bump. This class is the only writer of the table, so no change is missed.
 */
class SettingsDao internal constructor(
    private val sql: SupportSQLiteDatabase,
) : SettingsStorage {
    private val version = MutableStateFlow(0L)

    override val values: Flow<Map<String, String?>> =
        version.map {
            withContext(MsgrDb.dispatcher) {
                sql.query("SELECT key, value FROM settings").use { cursor ->
                    buildMap {
                        while (cursor.moveToNext()) {
                            put(cursor.getString(0), if (cursor.isNull(1)) null else cursor.getString(1))
                        }
                    }
                }
            }
        }

    override suspend fun put(
        key: String,
        value: String,
    ) {
        withContext(MsgrDb.dispatcher) { putNow(key, value) }
    }

    /**
     * [put] for a caller already on [MsgrDb.dispatcher] inside its own write (MSGR-11.88-ANDROID: ConversationDao
     * records the Note to Self deletion in the same transaction as the delete), so this class stays the table's only
     * writer and [values] still re-reads. Blocking; call on [MsgrDb.dispatcher].
     */
    internal fun putNow(
        key: String,
        value: String,
    ) {
        sql.execSQL("INSERT OR REPLACE INTO settings (key, value) VALUES (?, ?)", arrayOf<Any?>(key, value))
        version.update { it + 1 }
    }
}
