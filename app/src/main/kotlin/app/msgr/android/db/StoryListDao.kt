package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.stories.StoryList
import app.msgr.core.stories.StoryListCodec
import app.msgr.core.stories.StoryListStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * msgr.db's `story_lists` table (migration 0024, MSGR-23.8-ANDROID) as :core's [StoryListStore]: each custom story
 * list's id, name and the accounts it holds as a JSON array. The table's ONLY writer. The rows live inside SQLCipher
 * and are never sent, synced, archived or logged; who a list reaches is re-derived at send time, so the array is never
 * trusted as an audience on its own.
 *
 * Blocking, like StoryDao: every [StoryListStore] call runs on [MsgrDb.dispatcher] (Messaging wraps this class with
 * dbHopping); [lists] and [saveAsync] hop there themselves for the screens.
 */
class StoryListDao internal constructor(
    private val sql: SupportSQLiteDatabase,
) : StoryListStore {
    private val version = MutableStateFlow(0L)

    /** Every list, re-read after each write. Collect on any thread. */
    val changes: Flow<List<StoryList>> = version.map { withContext(MsgrDb.dispatcher) { lists() } }

    override fun lists(): List<StoryList> = sql
        .query("SELECT id, name, acis_json FROM story_lists ORDER BY rowid")
        .use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    // A row this build cannot decode is skipped, never fatal: it must not hide the lists around it.
                    val acis = StoryListCodec.decode(cursor.getString(2)) ?: continue
                    add(StoryList(cursor.getString(0), cursor.getString(1), acis))
                }
            }
        }

    override fun list(id: String): StoryList? = lists().firstOrNull { it.id == id }

    override fun put(list: StoryList) {
        sql.execSQL(
            """INSERT INTO story_lists (id, name, acis_json) VALUES (?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET name = excluded.name, acis_json = excluded.acis_json""",
            arrayOf<Any?>(list.id, list.name, StoryListCodec.encode(list.acis)),
        )
        version.value += 1
    }

    override fun delete(id: String) {
        sql.execSQL("DELETE FROM story_lists WHERE id = ?", arrayOf<Any?>(id))
        version.value += 1
    }

    /** Saves [list] from any thread (the picker's Save). */
    suspend fun saveAsync(list: StoryList) = withContext(MsgrDb.dispatcher) { put(list) }

    /** The lists from any thread (the composer's Send to card). */
    suspend fun listsAsync(): List<StoryList> = withContext(MsgrDb.dispatcher) { lists() }
}
