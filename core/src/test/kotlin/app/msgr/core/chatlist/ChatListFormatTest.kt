package app.msgr.core.chatlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class ChatListFormatTest {
    private val zone = ZoneId.of("Europe/London")

    private fun at(text: String): Long = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    // Pinned "now": Thursday 2026-12-10 15:00 in a fixed zone and locale, so no device setting can move a label.
    private val formatter = ChatTimeFormatter(clock = { at("2026-12-10T15:00") }, zone = zone, locale = Locale.UK)

    @Test
    fun `a time earlier today reads as HH mm`() {
        val label = formatter.format(at("2026-12-10T14:02"))

        assertEquals("14:02", label, "today 14:02 formatted as $label")
    }

    @Test
    fun `23 30 yesterday reads as Yesterday`() {
        val label = formatter.format(at("2026-12-09T23:30"))

        assertEquals("Yesterday", label, "yesterday 23:30 formatted as $label")
    }

    @Test
    fun `three days ago reads as the short weekday name`() {
        val label = formatter.format(at("2026-12-07T14:02"))

        assertEquals("Mon", label, "three days ago formatted as $label")
    }

    @Test
    fun `exactly seven days ago is a short month date, not today's weekday name`() {
        val label = formatter.format(at("2026-12-03T14:02"))

        assertEquals("Dec 3", label, "seven days ago formatted as $label")
    }

    @Test
    fun `ten days ago this year reads as a short month date, never dd MM`() {
        val label = formatter.format(at("2026-11-30T09:30"))

        assertEquals("Nov 30", label, "ten days ago formatted as $label")
    }

    @Test
    fun `a prior year adds the year to the short month date`() {
        val label = formatter.format(at("2025-12-06T14:02"))

        assertEquals("Dec 6, 2025", label, "a date last year formatted as $label")
    }

    @Test
    fun `a future-dated time from a skewed sender clock reads as its date`() {
        val label = formatter.format(at("2026-12-12T09:00"))

        assertEquals("Dec 12", label, "a future time formatted as $label")
    }

    @Test
    fun `a date in September reads as the three-letter Sep, not en-GB's Sept`() {
        val label = formatter.format(at("2026-09-09T14:02"))

        assertEquals("Sep 9", label, "a September date this year formatted as $label")
    }

    @Test
    fun `a September date in a prior year reads as Sep with its year`() {
        val label = formatter.format(at("2025-09-30T14:02"))

        assertEquals("Sep 30, 2025", label, "a September date last year formatted as $label")
    }

    @Test
    fun `every month of the year reads as its three-letter short form`() {
        // Each sample is 7+ days before the pinned now, so the month formatter produces every label.
        val samples =
            listOf(
                "2026-01-15T10:00" to "Jan 15",
                "2026-02-15T10:00" to "Feb 15",
                "2026-03-15T10:00" to "Mar 15",
                "2026-04-15T10:00" to "Apr 15",
                "2026-05-15T10:00" to "May 15",
                "2026-06-15T10:00" to "Jun 15",
                "2026-07-15T10:00" to "Jul 15",
                "2026-08-15T10:00" to "Aug 15",
                "2026-09-15T10:00" to "Sep 15",
                "2026-10-15T10:00" to "Oct 15",
                "2026-11-15T10:00" to "Nov 15",
                "2026-12-01T10:00" to "Dec 1",
            )

        val actual = samples.map { (time, _) -> formatter.format(at(time)) }

        assertEquals(samples.map { it.second }, actual, "month labels were $actual")
    }

    @Test
    fun `a voice message previews its duration as m ss`() {
        val preview = ChatListFormat.preview(row(kind = "voice", meta = """{"durationMs":42000}"""))

        assertEquals("Voice message · 0:42", preview.text, "voice preview ${preview.text}")
        assertFalse(preview.isDraft, "voice preview flagged as draft: $preview")
    }

    @Test
    fun `photos preview names the sender and the count`() {
        val preview = ChatListFormat.preview(row(kind = "photos", meta = """{"sender":"Sofia","count":6}"""))

        assertEquals("Sofia sent 6 photos", preview.text, "photos preview ${preview.text}")
    }

    @Test
    fun `a direct chat's incoming photos name the peer by the current title, a group by its member, own photos none`() {
        // MSGR-2.11-ANDROID: the stored sender may be a stale name or a restored chat's aci;
        // the chat was retitled since.
        val photos = row(kind = "photos", meta = """{"sender":"$ACI","count":3}""")
        val direct = ChatListFormat.preview(photos.copy(title = "Mara")).text
        val untitled = ChatListFormat.preview(photos).text
        val group = ChatListFormat.preview(photos.copy(kind = ConversationKind.Group, title = "Team")).text
        val own = ChatListFormat.preview(row(kind = "photos", meta = """{"count":2}""").copy(title = "Mara")).text

        assertEquals("Mara sent 3 photos", direct, "direct photos preview $direct")
        assertEquals("$ACI sent 3 photos", untitled, "untitled direct photos preview $untitled")
        assertEquals("$ACI sent 3 photos", group, "group photos preview $group")
        assertEquals("Sent 2 photos", own, "own photos preview $own")
    }

    @Test
    fun `a missed call previews as Missed voice call`() {
        val preview = ChatListFormat.preview(row(kind = "missed_call"))

        assertEquals("Missed voice call", preview.text, "missed-call preview ${preview.text}")
    }

    @Test
    fun `an ended call previews as Voice call m ss, and video calls say so`() {
        val voice = ChatListFormat.preview(row(kind = "ended_call", meta = """{"durationMs":65000}"""))
        val video = ChatListFormat.preview(row(kind = "ended_call", meta = """{"durationMs":7000,"video":true}"""))
        val missedVideo = ChatListFormat.preview(row(kind = "missed_call", meta = """{"video":true}"""))

        assertEquals("Voice call · 1:05", voice.text, "ended voice call preview ${voice.text}")
        assertEquals("Video call · 0:07", video.text, "ended video call preview ${video.text}")
        assertEquals("Missed video call", missedVideo.text, "missed video call preview ${missedVideo.text}")
    }

    @Test
    fun `a file previews as its file name`() {
        val preview = ChatListFormat.preview(row(kind = "file", meta = """{"fileName":"Boarding pass.pdf"}"""))

        assertEquals("Boarding pass.pdf", preview.text, "file preview ${preview.text}")
    }

    @Test
    fun `a non-empty draft wins over the last message and is flagged for warn`() {
        val preview =
            ChatListFormat.preview(row(kind = "text", text = "See you then", draft = "I can cover Thursday if"))

        assertEquals("Draft: I can cover Thursday if", preview.text, "draft preview ${preview.text}")
        assertTrue(preview.isDraft, "draft preview not flagged: $preview")
    }

    @Test
    fun `a blank draft does not override the text body`() {
        val preview = ChatListFormat.preview(row(kind = "text", text = "Call me when you're free", draft = " "))

        assertEquals("Call me when you're free", preview.text, "text preview ${preview.text}")
    }

    @Test
    fun `malformed meta still renders a preview instead of throwing`() {
        val preview = ChatListFormat.preview(row(kind = "voice", meta = "{not json"))

        assertEquals("Voice message · 0:00", preview.text, "malformed-meta preview ${preview.text}")
    }

    @Test
    fun `initials come from the first two words, or two letters of a single word`() {
        val cases = mapOf("Mara Okafor" to "MO", "Tenants Union of Leeds" to "TU", "Family" to "FA", "  " to "")

        cases.forEach { (title, expected) ->
            val actual = ChatListFormat.initials(title)
            assertEquals(expected, actual, "initials of '$title' were '$actual'")
        }
    }

    @Test
    fun `the self conversation is titled Note to Self whatever it stores`() {
        val title = ChatListFormat.displayTitle(ConversationRow(id = "me", kind = ConversationKind.Self, title = "x"))

        assertEquals("Note to Self", title, "self title $title")
    }

    @Test
    fun `the mention badge follows preview meta`() {
        assertTrue(ChatListFormat.hasMention(row(kind = "text", meta = """{"mention":true}""")), "mention missed")
        assertFalse(ChatListFormat.hasMention(row(kind = "text")), "mention reported without meta")
    }

    @Test
    fun `a row's toString carries no title, preview or draft`() {
        val row = row(kind = "text", text = "secret body", draft = "secret draft").copy(title = "Secret Name")

        val shown = row.toString()

        assertFalse(shown.contains("secret", ignoreCase = true), "toString leaked content: $shown")
    }

    private fun row(
        kind: String,
        text: String? = null,
        meta: String? = null,
        draft: String? = null,
    ) = ConversationRow(id = "c1", previewKind = kind, previewText = text, previewMeta = meta, draft = draft)

    private companion object {
        const val ACI = "00000000-0000-4000-8000-00000000000b"
    }
}
