package app.msgr.core.content

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The two story fields of MSGR-23.5-ANDROID — `text.storyContext` and `reaction.story` — whose send side iOS owns
 * (MSGR-23.6-IOS): its `story-reply` / `story-reaction` vectors are sorted-key documents, so a document carrying either
 * field is written in that form ([sortKeys]); every other document keeps this codec's MSGR-3.6 field order and bytes.
 * Decoding is key-order tolerant, so older readers still read both documents (the fields themselves they ignore).
 */
internal object StoryReplyJson {
    const val STORY_CONTEXT = "storyContext"
    const val STORY = "story"

    /** True when [content] carries a story field and so is written in iOS's sorted-key canonical form. */
    fun isSorted(content: Content): Boolean = when (content) {
        is Content.Text -> content.storyContext != null
        is Content.Reaction -> content.story
        else -> false
    }

    /** `{"authorAci":…,"timestamp":…}`. */
    fun write(context: StoryContext): JsonObject = buildJsonObject {
        put("authorAci", context.authorAci)
        put("timestamp", context.timestamp)
    }

    /**
     * The optional `storyContext`: absent is [Absent]; present, it must be an object with a lowercase-UUID `authorAci`
     * and an integer `timestamp`, or the whole text is unreadable ([Invalid]) — the iOS contract's rule.
     */
    fun readContext(element: JsonElement?): ContextRead {
        if (element == null) return ContextRead.Absent
        val obj = element as? JsonObject
        val author = (obj?.get("authorAci") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val timestamp = (obj?.get("timestamp") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val valid = author != null && NicknameSyncJson.isLowercaseUuid(author) && timestamp != null
        return if (valid) {
            ContextRead.Present(StoryContext(checkNotNull(author), checkNotNull(timestamp)))
        } else {
            ContextRead.Invalid
        }
    }

    /** The optional `story` flag: absent reads false, a non-boolean is null (the reaction is unreadable). */
    fun readStoryFlag(element: JsonElement?): Boolean? {
        if (element == null) return false
        return (element as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    }

    /** [json] with its keys in ascending order at every level — iOS's `JSONEncoder.sortedKeys` canonical form. */
    fun sortKeys(json: JsonElement): JsonElement = when (json) {
        is JsonObject -> JsonObject(json.entries.sortedBy { it.key }.associate { it.key to sortKeys(it.value) })
        is JsonArray -> JsonArray(json.map(::sortKeys))
        else -> json
    }

    /** What [readContext] found. */
    sealed interface ContextRead {
        data object Absent : ContextRead

        data object Invalid : ContextRead

        data class Present(
            val context: StoryContext,
        ) : ContextRead
    }
}
