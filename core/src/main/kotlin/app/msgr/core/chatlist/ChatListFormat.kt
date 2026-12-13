package app.msgr.core.chatlist

import app.msgr.core.messaging.MessageStatus
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.TextStyle
import java.time.temporal.ChronoField
import java.util.Locale

/**
 * The chat list's timestamp column (MSGR-3.5-ANDROID, cutoffs per MSGR-34.5-ANDROID): "HH:mm" for today,
 * "Yesterday", the short weekday name two to six calendar days ago, else the short month date ("Dec 3", with the year
 * — "Dec 6, 2025" — outside the current year). The day bucket is [CalendarDays], the one local-calendar-day rule the
 * conversation's labels share. Takes an injected [clock], [zone] and [locale] so the rule is pinned by a JVM test
 * rather than by whatever day and device the test happens to run on.
 *
 * The month text is a fixed three-letter table (SHORT_MONTHS), not locale data (MSGR-11.245): en-GB's CLDR/ICU
 * renders September as "Sept", and the JVM's CLDR (the tests) and Android's ICU (devices) are separate datasets, so
 * only a fixed table lets a JVM test prove the text the device shows. The weekday still follows the injected [locale].
 */
class ChatTimeFormatter(
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    private val locale: Locale = Locale.UK,
) {
    private val days = CalendarDays(clock, zone, locale)
    private val time = DateTimeFormatter.ofPattern("HH:mm", locale)
    private val monthDay = monthFormatter(" d")
    private val monthDayYear = monthFormatter(" d, yyyy")

    private fun monthFormatter(rest: String): DateTimeFormatter = DateTimeFormatterBuilder()
        .appendText(ChronoField.MONTH_OF_YEAR, SHORT_MONTHS)
        .appendPattern(rest)
        .toFormatter(locale)

    /** The label for a message sent at [epochMillis]. */
    fun format(epochMillis: Long): String {
        val then = days.local(epochMillis)
        val day = days.classify(epochMillis)
        return when (day.distance) {
            DayDistance.SameDay -> time.format(then)
            DayDistance.PreviousDay -> YESTERDAY
            DayDistance.TwoToSixDaysAgo -> then.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
            // A week or more ago, or in the future (a skewed sender clock): the unambiguous date.
            DayDistance.SevenOrMoreDaysAgo, DayDistance.Later ->
                (if (day.inCurrentYear) monthDay else monthDayYear).format(then)
        }
    }

    private companion object {
        const val YESTERDAY = "Yesterday"
    }
}

/**
 * The fixed three-letter month names (MSGR-11.245), keyed by ChronoField.MONTH_OF_YEAR (January = 1); shared by
 * [ChatTimeFormatter] and the conversation's day-and-time label (MSGR-34.1) so neither reads en-GB's "Sept".
 */
internal val SHORT_MONTHS: Map<Long, String> =
    listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        .withIndex()
        .associate { (index, name) -> (index + 1).toLong() to name }

/** A row's one-line preview; [isDraft] tells the UI to render it in the warn color. */
data class ChatPreview(
    val text: String,
    val isDraft: Boolean = false,
)

/** What the chat list draws before a row's preview for its newest message's delivery state. */
enum class StatusMark { Sending, Failed }

/** The chat list's text rules: preview line, display title, avatar initials and the mention badge. */
object ChatListFormat {
    /** The title shown for the self conversation, whatever its stored title says. */
    const val NOTE_TO_SELF = "Note to Self"

    private const val SECONDS_PER_MINUTE = 60
    private const val MILLIS_PER_SECOND = 1000

    /**
     * The preview line for [row]: a non-empty draft wins ("Draft: …"), otherwise it is built from preview_kind —
     * text → the body, voice → "Voice message · m:ss", photos → "<Name> sent N photos", missed_call →
     * "Missed voice call" (or video), ended_call → "Voice call · m:ss" (or video, MSGR-8.2-ANDROID), file → the file
     * name.
     */
    fun preview(row: ConversationRow): ChatPreview {
        val draft = row.draft
        if (!draft.isNullOrBlank()) return ChatPreview("Draft: $draft", isDraft = true)
        val meta = PreviewMeta(row.previewMeta)
        val text = row.previewText.orEmpty()
        val video = meta.boolean("video") == true
        val line =
            when (PreviewKind.fromSql(row.previewKind)) {
                PreviewKind.Voice -> "Voice message · " + duration(meta.long("durationMs") ?: 0L)
                PreviewKind.Photos -> photos(photosSender(row, meta.string("sender")), meta.int("count") ?: 1)
                PreviewKind.MissedCall -> if (video) "Missed video call" else "Missed voice call"
                PreviewKind.EndedCall ->
                    (if (video) "Video call · " else "Voice call · ") + duration(meta.long("durationMs") ?: 0L)
                PreviewKind.File -> meta.string("fileName") ?: text
                PreviewKind.Text, null -> text
            }
        return ChatPreview(line)
    }

    /** "Note to Self" for the self conversation; otherwise the stored title (blank when there is none yet). */
    fun displayTitle(row: ConversationRow): String {
        val self = row.kind == ConversationKind.Self
        return if (self) NOTE_TO_SELF else row.title.orEmpty()
    }

    /**
     * Avatar initials: the first letters of the title's first two words ("Mara Okafor" → "MO"); a one-word title
     * gives its first two letters ("Family" → "FA"), so the avatar always reads as two letters when it can.
     */
    fun initials(title: String): String {
        val words = title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val letters =
            when {
                words.isEmpty() -> ""
                words.size == 1 -> words[0].take(2)
                else -> "${words[0].first()}${words[1].first()}"
            }
        return letters.uppercase(Locale.ROOT)
    }

    /**
     * The mark drawn before a row's preview (MSGR-31.19-ANDROID): [StatusMark.Sending] while the newest message is
     * still being sent, [StatusMark.Failed] once it could not be (tap it in the chat to retry), otherwise none. The
     * ONE rule; a sent, delivered or read message, or a conversation with none, draws nothing.
     */
    fun statusMark(row: ConversationRow): StatusMark? = when (row.lastStatus) {
        MessageStatus.Sending -> StatusMark.Sending
        MessageStatus.Failed -> StatusMark.Failed
        else -> null
    }

    /** True when the last message mentions this user (preview_meta's `mention: true`). */
    fun hasMention(row: ConversationRow): Boolean = PreviewMeta(row.previewMeta).boolean("mention") == true

    /** "m:ss" for a duration in milliseconds (42 000 → "0:42"). */
    fun duration(millis: Long): String {
        val seconds = millis.coerceAtLeast(0L) / MILLIS_PER_SECOND
        return "%d:%02d".format(Locale.ROOT, seconds / SECONDS_PER_MINUTE, seconds % SECONDS_PER_MINUTE)
    }

    /**
     * Who sent an incoming photos preview: in a direct conversation the only other sender is the peer, so it is the
     * conversation's CURRENT title (MSGR-2.11-ANDROID) — the name stored with the preview may predate a retitle, or be
     * the bare aci a restore titles the chat with until this device knows the contact. [stored] is null for this
     * device's own photos, which stay "Sent …"; a group keeps the stored member name.
     */
    private fun photosSender(
        row: ConversationRow,
        stored: String?,
    ): String? {
        if (stored.isNullOrBlank()) return stored
        val title = row.title?.takeIf { row.kind == ConversationKind.Direct && it.isNotBlank() }
        return title ?: stored
    }

    private fun photos(
        sender: String?,
        count: Int,
    ): String {
        val what = if (count == 1) "a photo" else "$count photos"
        return if (sender.isNullOrBlank()) "Sent $what" else "$sender sent $what"
    }
}

/** Typed reads of preview_meta's JSON object. Malformed or absent meta reads as empty: a bad row still renders. */
private class PreviewMeta(
    json: String?,
) {
    private val fields: JsonObject = parse(json)

    fun string(key: String): String? = primitive(key)?.contentOrNull

    fun long(key: String): Long? = primitive(key)?.longOrNull

    fun int(key: String): Int? = primitive(key)?.intOrNull

    fun boolean(key: String): Boolean? = primitive(key)?.booleanOrNull

    private fun primitive(key: String): JsonPrimitive? = fields[key] as? JsonPrimitive

    private companion object {
        val EMPTY = JsonObject(emptyMap())

        fun parse(json: String?): JsonObject = if (json.isNullOrBlank()) {
            EMPTY
        } else {
            try {
                Json.parseToJsonElement(json) as? JsonObject ?: EMPTY
            } catch (_: SerializationException) {
                EMPTY
            }
        }
    }
}
