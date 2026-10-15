package app.msgr.core.backup

import app.msgr.core.content.AttachmentJson
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The two backup tiers (MSGR-9.1-SERVER), as the wire and the archive header name them. */
enum class BackupTier(
    val wire: String,
) {
    /** The archive only (at most 100 MiB); attachments restore from the relay while it holds them (45 days). */
    Free("free"),

    /** The archive plus every attachment re-encrypted under its media key. */
    Paid("paid"),
    ;

    /** Lookup from the wire. */
    companion object {
        /** The tier named [wire], or null. */
        fun fromWire(wire: String?): BackupTier? = entries.firstOrNull { it.wire == wire }
    }
}

/** One line of a backup archive (MSGR-9.2-ANDROID; docs/content-schema.md, "Backup archive"). */
sealed interface BackupRecord {
    /** The first line: `{"v":1,"createdAt":<epoch ms>,"tier":"free|paid"}`. */
    data class Header(
        val createdAt: Long,
        val tier: BackupTier,
    ) : BackupRecord

    /** `{"t":"conversation","id","kind","peerAci"?,"groupId"?,"title","pinned","muted","timerSeconds"}`. */
    data class Conversation(
        val id: String,
        val kind: String,
        val peerAci: String?,
        val groupId: String?,
        val title: String,
        val pinned: Boolean,
        val muted: Boolean,
        val timerSeconds: Int,
    ) : BackupRecord {
        override fun toString(): String = "Conversation(id=$id)"
    }

    /**
     * `{"t":"message","conversationId","senderAci","timestamp","body"?,"quote"?,"status","expireTimerSeconds"?,
     * "attachments"?}` — the quote in the content document's `{timestamp, authorAci, text}` shape, the attachments in
     * its pointer shape.
     */
    data class Message(
        val conversationId: String,
        val senderAci: String,
        val timestamp: Long,
        val body: String?,
        val quote: Quote?,
        val status: String,
        val expireTimerSeconds: Int?,
        val attachments: List<AttachmentPointer>,
    ) : BackupRecord {
        override fun toString(): String = "Message(timestamp=$timestamp)"
    }

    /** `{"t":"reaction","conversationId","targetTimestamp","targetAuthorAci","authorAci","emoji"}`. */
    data class Reaction(
        val conversationId: String,
        val targetTimestamp: Long,
        val targetAuthorAci: String,
        val authorAci: String,
        val emoji: String,
    ) : BackupRecord {
        override fun toString(): String = "Reaction(targetTimestamp=$targetTimestamp)"
    }

    /** `{"t":"pin","conversationId","targetTimestamp","targetAuthorAci"}`. */
    data class Pin(
        val conversationId: String,
        val targetTimestamp: Long,
        val targetAuthorAci: String,
    ) : BackupRecord
}

/**
 * The archive's line codec (MSGR-9.2-ANDROID), the shapes MSGR-9.3-IOS reads and writes byte-compatibly: one JSON
 * object per line, fields in the contract's order, optional fields omitted when absent. [read] is strict — a line
 * that is not one of the shapes (or a header other than v 1) is null, and the importer refuses the whole archive.
 */
// detekt TooManyFunctions / ReturnCount: one object owns both directions of the five shapes, and each reader is a
// guard-clause parser whose early returns are "this line is unreadable".
@Suppress("TooManyFunctions", "ReturnCount")
object BackupRecords {
    /** The archive format version in the header. */
    const val VERSION = 1

    private const val TYPE = "t"
    private const val CONVERSATION = "conversation"
    private const val MESSAGE = "message"
    private const val REACTION = "reaction"
    private const val PIN = "pin"

    /** [record] as one line of JSON (no newline). */
    fun write(record: BackupRecord): String = when (record) {
        is BackupRecord.Header -> buildJsonObject {
            put("v", VERSION)
            put("createdAt", record.createdAt)
            put("tier", record.tier.wire)
        }
        is BackupRecord.Conversation -> buildJsonObject {
            put(TYPE, CONVERSATION)
            put("id", record.id)
            put("kind", record.kind)
            record.peerAci?.let { put("peerAci", it) }
            record.groupId?.let { put("groupId", it) }
            put("title", record.title)
            put("pinned", record.pinned)
            put("muted", record.muted)
            put("timerSeconds", record.timerSeconds)
        }
        is BackupRecord.Message -> message(record)
        is BackupRecord.Reaction -> buildJsonObject {
            put(TYPE, REACTION)
            put("conversationId", record.conversationId)
            put("targetTimestamp", record.targetTimestamp)
            put("targetAuthorAci", record.targetAuthorAci)
            put("authorAci", record.authorAci)
            put("emoji", record.emoji)
        }
        is BackupRecord.Pin -> buildJsonObject {
            put(TYPE, PIN)
            put("conversationId", record.conversationId)
            put("targetTimestamp", record.targetTimestamp)
            put("targetAuthorAci", record.targetAuthorAci)
        }
    }.toString()

    private fun message(record: BackupRecord.Message): JsonObject = buildJsonObject {
        put(TYPE, MESSAGE)
        put("conversationId", record.conversationId)
        put("senderAci", record.senderAci)
        put("timestamp", record.timestamp)
        record.body?.let { put("body", it) }
        record.quote?.let { quote ->
            put(
                "quote",
                buildJsonObject {
                    put("timestamp", quote.timestamp)
                    put("authorAci", quote.authorAci)
                    put("text", quote.text)
                },
            )
        }
        put("status", record.status)
        record.expireTimerSeconds?.let { put("expireTimerSeconds", it) }
        if (record.attachments.isNotEmpty()) put("attachments", AttachmentJson.write(record.attachments))
    }

    /** The record [line] holds, or null when it is not exactly one of the contract's shapes. */
    fun read(line: String): BackupRecord? {
        val json =
            try {
                Json.parseToJsonElement(line) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
        if (TYPE !in json) return readHeader(json)
        return when (json.string(TYPE)) {
            CONVERSATION -> readConversation(json)
            MESSAGE -> readMessage(json)
            REACTION -> readReaction(json)
            PIN -> readPin(json)
            else -> null
        }
    }

    private fun readHeader(json: JsonObject): BackupRecord.Header? {
        if (json.number("v")?.intOrNull != VERSION) return null
        val createdAt = json.number("createdAt")?.longOrNull ?: return null
        val tier = BackupTier.fromWire(json.string("tier")) ?: return null
        return BackupRecord.Header(createdAt, tier)
    }

    private fun readConversation(json: JsonObject): BackupRecord.Conversation? {
        val id = json.string("id") ?: return null
        val kind = json.string("kind")?.takeIf { it in CONVERSATION_KINDS } ?: return null
        val peerAci = json.optionalString("peerAci") ?: return null
        val groupId = json.optionalString("groupId") ?: return null
        val title = json.string("title") ?: return null
        val pinned = json.number("pinned")?.booleanOrNull ?: return null
        val muted = json.number("muted")?.booleanOrNull ?: return null
        val timer = json.number("timerSeconds")?.intOrNull?.takeIf { it >= 0 } ?: return null
        return BackupRecord.Conversation(id, kind, peerAci.value, groupId.value, title, pinned, muted, timer)
    }

    private fun readMessage(json: JsonObject): BackupRecord.Message? {
        val conversationId = json.string("conversationId") ?: return null
        val sender = json.string("senderAci") ?: return null
        val timestamp = json.number("timestamp")?.longOrNull ?: return null
        val body = json.optionalString("body") ?: return null
        val quote =
            when (val element = json["quote"]) {
                null -> null
                is JsonObject -> readQuote(element) ?: return null
                else -> return null
            }
        val status = json.string("status") ?: return null
        val timer =
            if ("expireTimerSeconds" in json) {
                json.number("expireTimerSeconds")?.intOrNull?.takeIf { it >= 0 } ?: return null
            } else {
                null
            }
        val attachments = if ("attachments" in json) AttachmentJson.read(json["attachments"]) ?: return null else null
        return BackupRecord.Message(
            conversationId,
            sender,
            timestamp,
            body.value,
            quote,
            status,
            timer,
            attachments.orEmpty(),
        )
    }

    private fun readQuote(json: JsonObject): Quote? {
        val timestamp = json.number("timestamp")?.longOrNull ?: return null
        val author = json.string("authorAci") ?: return null
        val text = json.string("text") ?: return null
        return Quote(timestamp, author, text)
    }

    private fun readReaction(json: JsonObject): BackupRecord.Reaction? {
        val conversationId = json.string("conversationId") ?: return null
        val targetTimestamp = json.number("targetTimestamp")?.longOrNull ?: return null
        val targetAuthor = json.string("targetAuthorAci") ?: return null
        val author = json.string("authorAci") ?: return null
        val emoji = json.string("emoji")?.takeIf { it.isNotEmpty() } ?: return null
        return BackupRecord.Reaction(conversationId, targetTimestamp, targetAuthor, author, emoji)
    }

    private fun readPin(json: JsonObject): BackupRecord.Pin? {
        val conversationId = json.string("conversationId") ?: return null
        val targetTimestamp = json.number("targetTimestamp")?.longOrNull ?: return null
        val targetAuthor = json.string("targetAuthorAci") ?: return null
        return BackupRecord.Pin(conversationId, targetTimestamp, targetAuthor)
    }

    /** The conversation kinds the archive carries (conversations.kind's CHECK). */
    val CONVERSATION_KINDS: Set<String> = setOf("direct", "group", "self")

    /** An optional string: absent is [value] null; present but not a string makes the caller's `?:` refuse. */
    private class Optional(
        val value: String?,
    )

    private fun JsonObject.optionalString(name: String): Optional? = when (val element: JsonElement? = this[name]) {
        null -> Optional(null)
        else -> (element as? JsonPrimitive)?.takeIf { it.isString }?.let { Optional(it.content) }
    }

    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeIf { it.isString }?.content
    }

    private fun JsonObject.number(name: String): JsonPrimitive? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeUnless { it.isString }
    }
}
