package app.msgr.core.content

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The `screenshotPolicy` and `screenshotLock` kinds' fields (MSGR-33.9-ANDROID; docs/content-schema.md "Screenshot
 * privacy", vectors `screenshot-policy`, `screenshot-lock`): a boolean and a `timestamp`, both required, written with
 * the keys in ascending order ([ContentCodec.encodeJson] sorts them); reading is key-order tolerant. A missing or
 * mistyped field makes the whole document Unsupported — never a policy cleared or a chat unlocked by a field the
 * reader could not read.
 */
// detekt ReturnCount: a guard-clause parser — each missing or mistyped field returns null (Unsupported).
@Suppress("ReturnCount")
internal object ScreenshotJson {
    private const val TIMESTAMP = "timestamp"
    private const val BLOCK_SCREENSHOTTERS = "blockScreenshotters"
    private const val LOCKED = "locked"

    /** The optional text field's key (read by [ContentCodec] for `text`). */
    const val TEXT_KEY = BLOCK_SCREENSHOTTERS

    /** [document]'s fields after `v` and `kind` (the codec sorts them). */
    fun JsonObjectBuilder.putPolicy(document: Content.ScreenshotPolicy) {
        put(BLOCK_SCREENSHOTTERS, document.blockScreenshotters)
        put(TIMESTAMP, document.timestamp)
    }

    /** [document]'s fields after `v` and `kind` (the codec sorts them). */
    fun JsonObjectBuilder.putLock(document: Content.ScreenshotLock) {
        put(LOCKED, document.locked)
        put(TIMESTAMP, document.timestamp)
    }

    /** The policy, or null when a field is missing or mistyped. */
    fun readPolicy(document: JsonObject): Content.ScreenshotPolicy? {
        val timestamp = document.long(TIMESTAMP) ?: return null
        val flag = document.boolean(BLOCK_SCREENSHOTTERS) ?: return null
        return Content.ScreenshotPolicy(timestamp, flag)
    }

    /** The lock report, or null when a field is missing or mistyped. */
    fun readLock(document: JsonObject): Content.ScreenshotLock? {
        val timestamp = document.long(TIMESTAMP) ?: return null
        val locked = document.boolean(LOCKED) ?: return null
        return Content.ScreenshotLock(timestamp, locked)
    }

    /** A text's optional flag: true only for a JSON `true`; absent, `false` or any other type reads as false. */
    fun readTextFlag(document: JsonObject): Boolean = document.boolean(TEXT_KEY) ?: false

    /** A JSON number, `true` or `false` — never a string, which could only be a mistyped field. */
    private fun JsonObject.literal(name: String): JsonPrimitive? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeUnless { it.isString }
    }

    private fun JsonObject.long(name: String): Long? = literal(name)?.longOrNull

    private fun JsonObject.boolean(name: String): Boolean? = literal(name)?.booleanOrNull
}
