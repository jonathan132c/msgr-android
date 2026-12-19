package app.msgr.core.content

import app.msgr.core.profile.ProfileKey
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * The content document's ONE byte form (MSGR-3.6-ANDROID; the rules and test vectors are docs/content-schema.md,
 * which iOS reproduces byte for byte; `reaction`, `edit` and `pin` since MSGR-5.6-ANDROID; `call` since
 * MSGR-8.2-ANDROID; the account-state `nicknameSync` since MSGR-18.4-ANDROID): UTF-8 JSON with `v` first, then
 * `kind`, then the fields in the spec table's order, absent optional fields omitted, no whitespace, non-ASCII as raw
 * UTF-8 and `/` unescaped; zero-padded to the next multiple of [PADDING_BLOCK] bytes before SessionCipher.encrypt (a
 * document that is already a multiple gets no padding).
 *
 * [decode] never throws: whatever it cannot read becomes [Content.Unsupported], so an envelope is never dropped.
 * Nothing here logs — a body never leaves this object except as the value it returns.
 */
// detekt TooManyFunctions / ReturnCount: one object owns the whole byte contract, and its readers are guard-clause
// parsers — each missing or mistyped field returns early, which is what turns a bad document into Unsupported.
// CyclomaticComplexMethod / LongMethod: toJson is one `when` over every kind, the byte contract's table in code.
@Suppress("TooManyFunctions", "ReturnCount", "CyclomaticComplexMethod", "LongMethod")
object ContentCodec {
    /** The only document version this build writes and reads. */
    const val VERSION = 1

    /** Padded documents are a multiple of this many bytes, so the ciphertext length leaks only a coarse size. */
    const val PADDING_BLOCK = 160

    /** Wire names of the kinds this build reads and writes. */
    const val KIND_TEXT = "text"
    const val KIND_RECEIPT = "receipt"
    const val KIND_TYPING = "typing"
    const val KIND_TIMER_UPDATE = "timerUpdate"
    const val KIND_SENT_SYNC = "sentSync"
    const val KIND_ATTACHMENT = "attachment"
    const val KIND_GROUP_KEY = "groupKey"
    const val KIND_SENDER_KEY_DISTRIBUTION = "senderKeyDistribution"
    const val KIND_REACTION = "reaction"
    const val KIND_EDIT = "edit"
    const val KIND_PIN = "pin"
    const val KIND_CALL = "call"

    /** MSGR-18.4-ANDROID: the account-state kind a private nickname travels to this account's own devices in. */
    const val KIND_NICKNAME_SYNC = "nicknameSync"

    /** MSGR-23.2-ANDROID: a story, sent under envelope type `story` and kept 24 h ([StoryJson]). */
    const val KIND_STORY = "story"

    /** MSGR-33.13-ANDROID: an admin disbanded a group; confirmed by GET /groups/{id} before anything is wiped. */
    const val KIND_GROUP_DISBAND = "groupDisband"

    /** MSGR-33.9-ANDROID: a direct chat's screenshot requirement, and one device's lock feedback for it. */
    const val KIND_SCREENSHOT_POLICY = "screenshotPolicy"
    const val KIND_SCREENSHOT_LOCK = "screenshotLock"

    /** MSGR-3.22-ANDROID: msgr-desktop's wire name for the own-device copy of a group text (iOS: [KIND_SENT_SYNC]). */
    const val KIND_GROUP_SENT_SYNC = "groupSentSync"

    /** A group key is exactly this many bytes (AES-256). */
    const val GROUP_KEY_BYTES = 32

    /** [content] as padded bytes, ready for SessionCipher.encrypt. Throws for [Content.Unsupported]. */
    fun encode(content: Content): ByteArray = pad(encodeJson(content).toByteArray(Charsets.UTF_8))

    /** [content]'s canonical JSON, unpadded. Throws IllegalArgumentException for [Content.Unsupported]. */
    fun encodeJson(content: Content): String {
        val json = toJson(content)
        // MSGR-23.5-ANDROID: a story reply / reaction is written in its iOS producer's sorted-key form
        // (StoryReplyJson); MSGR-33.13-ANDROID: so is a groupDisband, the disband contract's form; MSGR-6.14-ANDROID:
        // and a group attachment, MSGR-6.12-IOS's form.
        val groupAttachment = content is Content.Attachment && content.groupId != null
        // MSGR-33.9-ANDROID: the two screenshot kinds are sorted-key documents too.
        val screenshot = content is Content.ScreenshotPolicy || content is Content.ScreenshotLock
        val sorted = StoryReplyJson.isSorted(content) || content is Content.GroupDisband || groupAttachment
        val sortedKeys = sorted || screenshot
        return (if (sortedKeys) StoryReplyJson.sortKeys(json) else json).toString()
    }

    /** Reads a decrypted, padded document: trailing zero bytes are stripped first. */
    fun decode(padded: ByteArray): Content = decodeJson(String(unpad(padded), Charsets.UTF_8))

    /** Reads one unpadded JSON document; anything this build cannot read is [Content.Unsupported]. */
    fun decodeJson(json: String): Content {
        val document =
            try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return Content.Unsupported(null)
        val kind = document.string("kind")
        if (document.long("v") != VERSION.toLong()) return Content.Unsupported(kind)
        return readKind(kind, document) ?: Content.Unsupported(kind)
    }

    /** [bytes] zero-padded to the next multiple of [PADDING_BLOCK]; an exact multiple is returned unchanged. */
    fun pad(bytes: ByteArray): ByteArray {
        val blocks = (bytes.size + PADDING_BLOCK - 1) / PADDING_BLOCK
        return bytes.copyOf(maxOf(blocks, 1) * PADDING_BLOCK)
    }

    /** [padded] without its trailing zero bytes (JSON text never ends in one). */
    fun unpad(padded: ByteArray): ByteArray {
        var end = padded.size
        while (end > 0 && padded[end - 1] == ZERO) end--
        return padded.copyOf(end)
    }

    private const val ZERO: Byte = 0

    /** The optional key `text` and `attachment` documents share the sender's profile key in, written last. */
    private const val PROFILE_KEY = "profileKey"

    /** The optional key a `text` document lists the ACIs it mentions under, just before [PROFILE_KEY]. */
    private const val MENTIONS = "mentions"

    /** The fields `reaction`, `edit` and `pin` name their target message by (MSGR-5.6-ANDROID; never `timestamp`). */
    private const val TARGET_TIMESTAMP = "targetTimestamp"
    private const val TARGET_AUTHOR = "targetAuthorAci"

    private fun toJson(content: Content): JsonObject = buildJsonObject {
        put("v", VERSION)
        when (content) {
            is Content.Text -> {
                put("kind", KIND_TEXT)
                put("timestamp", content.timestamp)
                put("body", content.body)
                content.quote?.let { quote ->
                    putJsonObject("quote") {
                        put("timestamp", quote.timestamp)
                        put("authorAci", quote.authorAci)
                        put("text", quote.text)
                    }
                }
                content.expireTimerSeconds?.let { put("expireTimerSeconds", it) }
                if (content.mentions.isNotEmpty()) {
                    putJsonArray(MENTIONS) { content.mentions.forEach { add(JsonPrimitive(it)) } }
                }
                content.linkPreview?.let { put(LinkPreviewJson.KEY, LinkPreviewJson.write(it)) }
                content.profileKey?.let { put(PROFILE_KEY, it.toBase64()) }
                content.storyContext?.let { put(StoryReplyJson.STORY_CONTEXT, StoryReplyJson.write(it)) }
                // MSGR-33.9-ANDROID: after every other optional field, and only when true.
                if (content.blockScreenshotters) put(ScreenshotJson.TEXT_KEY, true)
            }
            is Content.Receipt -> {
                put("kind", KIND_RECEIPT)
                put("type", content.type.wire)
                putJsonArray("timestamps") { content.timestamps.forEach { add(JsonPrimitive(it)) } }
            }
            is Content.Typing -> {
                put("kind", KIND_TYPING)
                put("action", content.action.wire)
                put("timestamp", content.timestamp)
                // MSGR-22.1-ANDROID: optional, last; absent for a 1:1 signal so its bytes are unchanged.
                content.groupId?.let { put("groupId", it) }
            }
            is Content.TimerUpdate -> {
                put("kind", KIND_TIMER_UPDATE)
                put("timestamp", content.timestamp)
                put("expireTimerSeconds", content.expireTimerSeconds)
            }
            is Content.SentSync -> {
                put("kind", KIND_SENT_SYNC)
                put("destinationAci", content.destinationAci)
                put("timestamp", content.timestamp)
                put("content", nestedDocument(content.content))
            }
            is Content.GroupSentSync -> {
                // iOS's published form (MSGR-6.19-IOS): kind sentSync, a groupId, NO destinationAci.
                put("kind", KIND_SENT_SYNC)
                put("groupId", content.groupId)
                put("timestamp", content.timestamp)
                put("content", nestedDocument(content.content))
            }
            is Content.Attachment -> {
                put("kind", KIND_ATTACHMENT)
                put("timestamp", content.timestamp)
                put("attachments", AttachmentJson.write(content.attachments))
                content.body?.let { put("body", it) }
                content.expireTimerSeconds?.let { put("expireTimerSeconds", it) }
                // MSGR-6.14-ANDROID: present only on a group attachment, which encodeJson writes sorted.
                content.groupId?.let { put("groupId", it) }
                content.profileKey?.let { put(PROFILE_KEY, it.toBase64()) }
            }
            is Content.GroupKey, is Content.SenderKeyDistribution, is Content.GroupDisband -> putGroupDocument(content)
            is Content.ScreenshotPolicy -> {
                put("kind", KIND_SCREENSHOT_POLICY)
                with(ScreenshotJson) { putPolicy(content) }
            }
            is Content.ScreenshotLock -> {
                put("kind", KIND_SCREENSHOT_LOCK)
                with(ScreenshotJson) { putLock(content) }
            }
            // MSGR-5.6's kinds, 8.2's call, 18.4's nicknameSync, 23.2's story and Unsupported (throws): one helper
            // keeps this dispatch flat.
            is Content.Reaction, is Content.Edit, is Content.Pin, is Content.Call, is Content.Story,
            is Content.NicknameSync, is Content.Unsupported,
            -> putTargeted(content)
        }
    }

    /**
     * The MSGR-5.6-ANDROID kinds, each naming its target message by `targetTimestamp` first, and (MSGR-8.2-ANDROID)
     * call signaling, written by CallJson in the spec table's order, and (MSGR-23.2-ANDROID) a story by StoryJson.
     * Throws IllegalArgumentException for
     * [Content.Unsupported], which has no byte form.
     */
    private fun JsonObjectBuilder.putTargeted(content: Content) {
        when (content) {
            is Content.Call -> {
                put("kind", KIND_CALL)
                with(CallJson) { putCall(content) }
            }
            is Content.Story -> {
                put("kind", KIND_STORY)
                with(StoryJson) { putStory(content) }
            }
            is Content.NicknameSync -> {
                put("kind", KIND_NICKNAME_SYNC)
                with(NicknameSyncJson) { putNicknameSync(content) }
            }
            is Content.Reaction -> {
                put("kind", KIND_REACTION)
                put(TARGET_TIMESTAMP, content.targetTimestamp)
                put(TARGET_AUTHOR, content.targetAuthorAci)
                put("emoji", content.emoji)
                put("remove", content.remove)
                // MSGR-23.5-ANDROID: written only for a story reaction, so a message reaction keeps its bytes.
                if (content.story) {
                    put(StoryReplyJson.STORY, true)
                    content.timestamp?.let { put("timestamp", it) }
                }
            }
            is Content.Edit -> {
                put("kind", KIND_EDIT)
                put(TARGET_TIMESTAMP, content.targetTimestamp)
                put("body", content.body)
            }
            is Content.Pin -> {
                put("kind", KIND_PIN)
                put(TARGET_TIMESTAMP, content.targetTimestamp)
                put(TARGET_AUTHOR, content.targetAuthorAci)
                put("unpin", content.unpin)
            }
            else -> throw IllegalArgumentException("an Unsupported document cannot be encoded")
        }
    }

    /** The group kinds' fields (MSGR-6.2-ANDROID; groupDisband since MSGR-33.13-ANDROID), after `v`. */
    private fun JsonObjectBuilder.putGroupDocument(content: Content) {
        when (content) {
            is Content.GroupKey -> {
                put("kind", KIND_GROUP_KEY)
                put("groupId", content.groupId)
                put("key", b64(content.key))
                put("revision", content.revision)
            }
            is Content.SenderKeyDistribution -> {
                put("kind", KIND_SENDER_KEY_DISTRIBUTION)
                put("groupId", content.groupId)
                put("distributionMessage", b64(content.distributionMessage))
            }
            is Content.GroupDisband -> {
                put("kind", KIND_GROUP_DISBAND)
                with(GroupDisbandJson) { putGroupDisband(content) }
            }
            else -> throw IllegalArgumentException("not a group document")
        }
    }

    private fun nestedDocument(json: String): JsonObject = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: throw IllegalArgumentException("sentSync content is not a JSON object")

    private fun readKind(
        kind: String?,
        document: JsonObject,
    ): Content? = when (kind) {
        KIND_TEXT -> readText(document)
        KIND_RECEIPT -> readReceipt(document)
        KIND_TYPING -> readTyping(document)
        KIND_TIMER_UPDATE -> readTimer(document)
        KIND_SENT_SYNC -> readSentSync(document)
        KIND_GROUP_SENT_SYNC -> readGroupSentSync(document)
        KIND_ATTACHMENT -> readAttachment(document)
        KIND_GROUP_KEY -> readGroupKey(document)
        KIND_SENDER_KEY_DISTRIBUTION -> readSenderKeyDistribution(document)
        KIND_REACTION -> readReaction(document)
        KIND_EDIT -> readEdit(document)
        KIND_PIN -> readPin(document)
        KIND_CALL -> CallJson.read(document)
        KIND_NICKNAME_SYNC -> NicknameSyncJson.read(document)
        KIND_STORY -> StoryJson.read(document)
        KIND_GROUP_DISBAND -> GroupDisbandJson.read(document)
        KIND_SCREENSHOT_POLICY -> ScreenshotJson.readPolicy(document)
        KIND_SCREENSHOT_LOCK -> ScreenshotJson.readLock(document)
        else -> null
    }

    /**
     * A typing document; its optional `groupId` (MSGR-22.1-ANDROID) follows the group documents' rule: when present
     * it must be one safe id string, or the whole document is unreadable — never silently re-read as a 1:1 signal.
     */
    private fun readTyping(document: JsonObject): Content? {
        val action = TypingAction.entries.firstOrNull { it.wire == document.string("action") } ?: return null
        val timestamp = document.long("timestamp") ?: return null
        val groupId = if (document.containsKey("groupId")) groupId(document) ?: return null else null
        return Content.Typing(action, timestamp, groupId)
    }

    private fun readTimer(document: JsonObject): Content? {
        val timestamp = document.long("timestamp")
        val seconds = document.int("expireTimerSeconds")
        val valid = timestamp != null && seconds != null && seconds >= 0
        return if (valid) Content.TimerUpdate(checkNotNull(timestamp), checkNotNull(seconds)) else null
    }

    /**
     * A `sentSync`. MSGR-3.22-ANDROID: one naming a group — a `groupId` and no destination, iOS's "Group sent sync" —
     * is a [Content.GroupSentSync]; its `groupId` must be one safe id string or the whole document is unreadable, never
     * re-read as a 1:1 copy. A valid `groupId` wins over any `destinationAci`, as the producer's contract says.
     */
    private fun readSentSync(document: JsonObject): Content? {
        if (document.containsKey("groupId")) return readGroupSentSync(document)
        val destination = document.string("destinationAci")
        val timestamp = document.long("timestamp")
        val inner = document["content"] as? JsonObject
        return if (destination != null && timestamp != null && inner != null) {
            Content.SentSync(destination, timestamp, inner.toString())
        } else {
            null
        }
    }

    /** The group copy: `groupId`, `timestamp` and the nested `content` object, all required. */
    private fun readGroupSentSync(document: JsonObject): Content? {
        val groupId = groupId(document) ?: return null
        val timestamp = document.long("timestamp") ?: return null
        val inner = document["content"] as? JsonObject ?: return null
        return Content.GroupSentSync(groupId, timestamp, inner.toString())
    }

    private fun readText(document: JsonObject): Content? {
        val timestamp = document.long("timestamp") ?: return null
        val body = document.string("body") ?: return null
        val quote =
            when (val element = document["quote"]) {
                null -> null
                is JsonObject -> readQuote(element) ?: return null
                else -> return null
            }
        val timer =
            if (document.containsKey("expireTimerSeconds")) document.int("expireTimerSeconds") ?: return null else null
        // MSGR-5.12-ANDROID: an unreadable linkPreview is dropped, never the text (LinkPreviewJson).
        val preview = LinkPreviewJson.read(document[LinkPreviewJson.KEY])
        // MSGR-23.5-ANDROID: a present but malformed storyContext makes the text unreadable (the iOS contract).
        val story =
            when (val read = StoryReplyJson.readContext(document[StoryReplyJson.STORY_CONTEXT])) {
                StoryReplyJson.ContextRead.Absent -> null
                StoryReplyJson.ContextRead.Invalid -> return null
                is StoryReplyJson.ContextRead.Present -> read.context
            }
        // MSGR-33.9-ANDROID: a non-boolean blockScreenshotters reads as absent, never an Unsupported text.
        val blocks = ScreenshotJson.readTextFlag(document)
        return Content.Text(
            timestamp,
            body,
            quote,
            timer,
            profileKey(document),
            mentions(document),
            preview,
            story,
            blockScreenshotters = blocks,
        )
    }

    /**
     * The optional `mentions` (MSGR-6.2-ANDROID): an array of ACI strings. Anything else is dropped and the message
     * still reads, as with `profileKey` — a bad mention list must never hide a message.
     */
    private fun mentions(document: JsonObject): List<String> {
        val array = document[MENTIONS] as? JsonArray ?: return emptyList()
        val acis = array.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return if (acis.all { it != null }) acis.filterNotNull() else emptyList()
    }

    /**
     * A peer's groupId becomes one request path segment (GET /groups/{id}, PUT /groups/{id}/messages), so it must be
     * exactly one safe segment — the same rule as an attachment or invite-link id — or the document is unreadable.
     */
    private fun groupId(document: JsonObject): String? = document.string("groupId")?.takeIf(AttachmentPointer::isSafeId)

    private fun readGroupKey(document: JsonObject): Content? {
        val groupId = groupId(document) ?: return null
        val key = document.string("key")?.let(::unb64)?.takeIf { it.size == GROUP_KEY_BYTES } ?: return null
        val revision = document.int("revision")?.takeIf { it >= 0 } ?: return null
        return Content.GroupKey(groupId, key, revision)
    }

    private fun readSenderKeyDistribution(document: JsonObject): Content? {
        val groupId = groupId(document) ?: return null
        val message = document.string("distributionMessage")?.let(::unb64)?.takeIf { it.isNotEmpty() } ?: return null
        return Content.SenderKeyDistribution(groupId, message)
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    /** Standard padded base64, or null when [text] is not that. */
    private fun unb64(text: String): ByteArray? = try {
        Base64.getDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    /**
     * An attachment document. MSGR-6.14-ANDROID: the optional caption `body` must be a string, and the optional
     * `groupId` one safe id string (the typing rule), or the whole document is unreadable — never re-read as 1:1.
     */
    private fun readAttachment(document: JsonObject): Content? {
        val timestamp = document.long("timestamp") ?: return null
        val pointers = AttachmentJson.read(document["attachments"]) ?: return null
        val timer =
            if (document.containsKey("expireTimerSeconds")) document.int("expireTimerSeconds") ?: return null else null
        val body = if (document.containsKey("body")) document.string("body") ?: return null else null
        val groupId = if (document.containsKey("groupId")) groupId(document) ?: return null else null
        return Content.Attachment(timestamp, pointers, timer, profileKey(document), body, groupId)
    }

    private fun readReaction(document: JsonObject): Content? {
        val timestamp = document.long(TARGET_TIMESTAMP) ?: return null
        val author = document.string(TARGET_AUTHOR) ?: return null
        val emoji = document.string("emoji")?.takeIf { it.isNotEmpty() } ?: return null
        val remove = document.boolean("remove") ?: return null
        // MSGR-23.5-ANDROID: absent reads false; a mistyped `story` makes the reaction unreadable.
        val story = StoryReplyJson.readStoryFlag(document[StoryReplyJson.STORY]) ?: return null
        if (!story) return Content.Reaction(timestamp, author, emoji, remove)
        val sentAt = if (document.containsKey("timestamp")) document.long("timestamp") ?: return null else null
        return Content.Reaction(timestamp, author, emoji, remove, story = true, timestamp = sentAt)
    }

    private fun readEdit(document: JsonObject): Content? {
        val timestamp = document.long(TARGET_TIMESTAMP) ?: return null
        val body = document.string("body") ?: return null
        return Content.Edit(timestamp, body)
    }

    private fun readPin(document: JsonObject): Content? {
        val timestamp = document.long(TARGET_TIMESTAMP) ?: return null
        val author = document.string(TARGET_AUTHOR) ?: return null
        val unpin = document.boolean("unpin") ?: return null
        return Content.Pin(timestamp, author, unpin)
    }

    /**
     * The optional `profileKey` (MSGR-2.8-ANDROID): standard base64 of exactly 32 bytes. Anything else is dropped and
     * the message still reads — a bad key must never turn a readable message into an Unsupported one.
     */
    private fun profileKey(document: JsonObject): ProfileKey? {
        val value = document.string(PROFILE_KEY) ?: return null
        return ProfileKey.fromBase64(value)
    }

    private fun readQuote(quote: JsonObject): Quote? {
        val timestamp = quote.long("timestamp") ?: return null
        val author = quote.string("authorAci") ?: return null
        val text = quote.string("text") ?: return null
        return Quote(timestamp, author, text)
    }

    private fun readReceipt(document: JsonObject): Content? {
        val type = ReceiptType.entries.firstOrNull { it.wire == document.string("type") } ?: return null
        val array = document["timestamps"] as? JsonArray ?: return null
        val timestamps = array.map { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.longOrNull ?: return null }
        return Content.Receipt(type, timestamps)
    }

    /** A JSON string field; null when absent or not a string. */
    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeIf { it.isString }?.content
    }

    /** A JSON integer field; null when absent, a string, or not an integer. */
    private fun JsonObject.long(name: String): Long? = number(this[name])?.longOrNull

    private fun JsonObject.int(name: String): Int? = number(this[name])?.intOrNull

    /** A JSON boolean field; null when absent, a string, or not `true`/`false`. */
    private fun JsonObject.boolean(name: String): Boolean? = number(this[name])?.booleanOrNull

    private fun number(element: JsonElement?): JsonPrimitive? = (element as? JsonPrimitive)?.takeUnless { it.isString }
}
