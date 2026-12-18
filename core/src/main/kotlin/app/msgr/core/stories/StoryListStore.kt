package app.msgr.core.stories

import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * A custom story list (MSGR-23.8-ANDROID): a name and the accounts it holds. It lives only in msgr.db's SQLCipher
 * story_lists table — never sent, synced, archived or logged — so toString prints neither the name nor an aci.
 */
data class StoryList(
    val id: String,
    val name: String,
    val acis: List<String>,
) {
    override fun toString(): String = "StoryList(members=${acis.size})"
}

/** Custom lists in msgr.db; [InMemoryStoryListStore] and the app's SQLCipher DAO share one contract test. */
interface StoryListStore {
    /** Every list, in the order it was first saved. */
    fun lists(): List<StoryList>

    /** The list [id] names, or null. */
    fun list(id: String): StoryList?

    /** Saves [list]: a new id is appended, a known id is replaced in place. */
    fun put(list: StoryList)

    /** Deletes list [id]; nothing happens for an unknown id. */
    fun delete(id: String)
}

/** The acis_json column's codec: a JSON array of aci strings. */
object StoryListCodec {
    private val serializer = ListSerializer(String.serializer())

    /** [acis] as the stored JSON array. */
    fun encode(acis: List<String>): String = Json.encodeToString(serializer, acis)

    /** The acis [json] holds, or null when it is not a JSON array of strings (a row this build cannot read). */
    fun decode(json: String): List<String>? = try {
        Json.decodeFromString(serializer, json)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** A plain-memory [StoryListStore]: the contract's reference and the unit tests' store. */
class InMemoryStoryListStore : StoryListStore {
    private val rows = LinkedHashMap<String, StoryList>()

    override fun lists(): List<StoryList> = rows.values.toList()

    override fun list(id: String): StoryList? = rows[id]

    override fun put(list: StoryList) {
        rows[list.id] = list
    }

    override fun delete(id: String) {
        rows.remove(id)
    }
}
