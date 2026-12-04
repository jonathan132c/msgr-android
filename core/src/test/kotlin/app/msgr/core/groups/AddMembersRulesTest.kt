package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.profile.ContactProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * MSGR-6.4-ANDROID, the Add members rules ([AddMembersRules]) on the AddMembers artboard's people: Recent chats newest
 * first with Priya (a member) checked and disabled, blocked people / Note to Self / requests never offered, one
 * aci-keyed selection shared by both tabs, local search over the name and the username, the recency lines on a pinned
 * clock, and the names "You added …" shows.
 */
class AddMembersRulesTest {
    private val zone: ZoneId = ZoneOffset.UTC

    /** Noon on 2026-10-27 in [zone]: the pinned "now". */
    private val now = at(LocalDateTime.of(2026, 10, 27, 12, 0))

    private fun at(time: LocalDateTime): Long = time.toInstant(ZoneOffset.UTC).toEpochMilli()

    // detekt LongParameterList: a test row builder; every flag is defaulted and each case names the one it varies.
    @Suppress("LongParameterList")
    private fun direct(
        aci: String?,
        title: String,
        lastMessageAt: Long?,
        request: Boolean = false,
        blocked: Boolean = false,
        kind: ConversationKind = ConversationKind.Direct,
    ) = ConversationRow(
        id = "c-$title",
        kind = kind,
        peerAci = aci,
        title = title,
        request = request,
        blocked = blocked,
        lastMessageAt = lastMessageAt,
    )

    private val conversations =
        listOf(
            direct(JONAS, "Jonas Reyes", now - DAY),
            direct(MARA, "Mara Okafor", now - HOUR),
            direct(PRIYA, "Priya Lal", now - 2 * DAY),
            direct(DAD, "Dad", now - 2 * HOUR),
            direct(BLOCKED, "Blocked Bob", now - MINUTE, blocked = true),
            direct(REQUEST, "Stranger", now - MINUTE, request = true),
            direct(SELF, "Note to Self", now, kind = ConversationKind.Self),
            direct(null, "Tenants Union", now, kind = ConversationKind.Group),
        )

    private val contacts =
        mapOf(
            JONAS to ContactProfile(JONAS, name = "Jonas Reyes", username = "jr.42"),
            DAD to ContactProfile(DAD, username = "kdad"),
            PRIYA to ContactProfile(PRIYA, name = "Priya Lal"),
        )

    private fun recent(
        selected: Set<String> = emptySet(),
        query: String = "",
    ): List<AddMembersRow> {
        val candidates = AddMembersRules.recentCandidates(conversations, SELF, contacts::get, UNNAMED)
        return AddMembersRules.recentRows(candidates, setOf(SELF, PRIYA), selected, query, now, zone)
    }

    @Test
    fun `recent chats are newest first, members checked and disabled, and blocked, self and requests never appear`() {
        val rows = recent()

        assertEquals(listOf("Mara Okafor", "Dad", "Jonas Reyes", "Priya Lal"), rows.map { it.name }, "order")
        val priya = rows.single { it.aci == PRIYA }
        assertEquals(AddMembersLine.AlreadyInGroup, priya.line, "Priya's line")
        assertTrue(priya.checked && !priya.enabled, "Priya's row: $priya")
        assertTrue(rows.filter { it.aci != PRIYA }.none { it.checked || !it.enabled }, "the others: $rows")
        assertEquals(listOf("MO", "DA", "JR", "PL"), rows.map { it.initials }, "initials")
    }

    @Test
    fun `a member cannot be toggled and a tap toggles anyone else in selection order`() {
        val roster = setOf(SELF, PRIYA)

        val unchanged = AddMembersRules.toggle(setOf(MARA), PRIYA, roster)
        val two = AddMembersRules.toggle(AddMembersRules.toggle(emptySet(), MARA, roster), JONAS, roster)
        val one = AddMembersRules.toggle(two, MARA, roster)

        assertEquals(setOf(MARA), unchanged, "a tap on Priya")
        assertEquals(listOf(MARA, JONAS), two.toList(), "Mara then Jonas")
        assertEquals(listOf(JONAS), one.toList(), "Mara tapped again")
    }

    @Test
    fun `one selection checks the same person in both tabs`() {
        val selected = setOf(JONAS)
        val discovered =
            listOf(
                contacts.getValue(JONAS).copy(e164 = "+15550100"),
                ContactProfile(MARA, name = "Mara Okafor", e164 = "+15550101"),
            )
        val inContacts =
            AddMembersRules.contactCandidates(
                discovered,
                blocked = emptySet(),
                selfAci = SELF,
                unnamed = UNNAMED,
            )

        val contactRows = AddMembersRules.contactRows(inContacts, setOf(SELF, PRIYA), selected, "")

        assertTrue(recent(selected).single { it.aci == JONAS }.checked, "Jonas under Recent chats")
        val jonas = contactRows.single { it.aci == JONAS }
        assertTrue(jonas.checked, "Jonas under Contacts: $jonas")
        assertEquals(AddMembersLine.InYourContacts, jonas.line, "Jonas's contacts line")
        assertFalse(contactRows.single { it.aci == MARA }.checked, "Mara under Contacts")
        assertEquals(listOf("Jonas Reyes", "Mara Okafor"), contactRows.map { it.name }, "contacts by name")
    }

    @Test
    fun `contacts are only discovered people, never blocked or self, and never named by their number`() {
        val profiles =
            listOf(
                ContactProfile(MARA, name = "Mara Okafor", e164 = "+447700900123"),
                ContactProfile(DAD, e164 = "+447700900456"),
                ContactProfile(BLOCKED, name = "Blocked Bob", e164 = "+447700900789"),
                ContactProfile(SELF, name = "Me", e164 = "+447700900000"),
                ContactProfile(JONAS, name = "Jonas Reyes"),
            )

        val rows = AddMembersRules.contactCandidates(profiles, setOf(BLOCKED), SELF, UNNAMED)

        assertEquals(listOf(MARA, DAD), rows.map { it.aci }, "offered contacts")
        assertEquals(UNNAMED, rows.single { it.aci == DAD }.name, "a contact known only by number")
        assertTrue(rows.none { AddMembersRules.looksLikeNumber(it.name) }, "a number was shown: $rows")
    }

    @Test
    fun `MSGR-30_2 a row is verified only when the peer's direct conversation reads verified, in either tab`() {
        val chats =
            listOf(
                direct(MARA, "Mara Okafor", now - HOUR).copy(verified = true),
                direct(JONAS, "Jonas Reyes", now - DAY),
                direct(null, "Tenants Union", now, kind = ConversationKind.Group).copy(verified = true),
            )
        val discovered =
            listOf(
                ContactProfile(MARA, name = "Mara Okafor", e164 = "+15550101"),
                ContactProfile(JONAS, name = "Jonas Reyes", e164 = "+15550100"),
                ContactProfile(DAD, name = "Dad", e164 = "+15550102"),
            )

        val verified = AddMembersRules.verifiedPeers(chats)
        val recentRows =
            AddMembersRules.recentRows(
                AddMembersRules.recentCandidates(chats, SELF, contacts::get, UNNAMED),
                emptySet(),
                emptySet(),
                "",
                now,
                zone,
            )
        val contactRows =
            AddMembersRules.contactRows(
                AddMembersRules.contactCandidates(discovered, emptySet(), SELF, UNNAMED, verified),
                emptySet(),
                emptySet(),
                "",
            )

        assertEquals(setOf(MARA), verified, "verified peers (a group's flag is never a peer's)")
        assertEquals(mapOf(MARA to true, JONAS to false), recentRows.associate { it.aci to it.verified }, "recent")
        assertEquals(
            mapOf(DAD to false, JONAS to false, MARA to true),
            contactRows.associate { it.aci to it.verified },
            "contacts (Dad has no conversation, so is never verified)",
        )
    }

    @Test
    fun `a conversation titled with a number is never shown by it`() {
        val numbered = listOf(direct(DAD, "+44 7700 900456", now))
        val known = mapOf(DAD to ContactProfile(DAD, e164 = "+447700900456"))

        val rows = AddMembersRules.recentCandidates(numbered, SELF, known::get, UNNAMED)

        assertEquals(listOf(UNNAMED), rows.map { it.name }, "names")
        assertTrue(AddMembersRules.looksLikeNumber("+44 7700 900456"), "a spaced number")
        assertFalse(AddMembersRules.looksLikeNumber("Dad"), "a name")
        assertNull(AddMembersRules.displayName(DAD, known[DAD], DAD), "an aci title")
    }

    @Test
    fun `search matches the name or the username, ignoring case, and keeps everyone for a blank query`() {
        val byName = recent(query = "jon").map { it.aci }
        val byUsername = recent(query = "KDAD").map { it.aci }
        val usernameOnly = recent(query = "jr.4").map { it.aci }

        assertEquals(listOf(JONAS), byName, "'jon'")
        assertEquals(listOf(DAD), byUsername, "'KDAD' matches Dad's username")
        assertEquals(listOf(JONAS), usernameOnly, "'jr.4' is only in Jonas's username")
        assertTrue(recent(query = "zz").isEmpty(), "'zz'")
        assertEquals(4, recent(query = "  ").size, "a blank query")
    }

    @Test
    fun `recency lines follow calendar days on the pinned clock`() {
        val line = { time: LocalDateTime -> AddMembersRules.recency(at(time), now, zone) }

        assertEquals(AddMembersLine.MessagedToday, line(LocalDateTime.of(2026, 10, 27, 0, 0)), "today 00:00")
        assertEquals(AddMembersLine.MessagedYesterday, line(LocalDateTime.of(2026, 10, 26, 23, 59)), "yesterday 23:59")
        assertEquals(AddMembersLine.MessagedYesterday, line(LocalDateTime.of(2026, 10, 26, 0, 0)), "yesterday 00:00")
        assertEquals(AddMembersLine.MessagedThisWeek, line(LocalDateTime.of(2026, 10, 25, 23, 59)), "two days ago")
        assertEquals(AddMembersLine.MessagedThisWeek, line(LocalDateTime.of(2026, 10, 21, 12, 0)), "six days ago")
        assertEquals(AddMembersLine.MessagedLastWeek, line(LocalDateTime.of(2026, 10, 20, 12, 0)), "seven days ago")
        assertEquals(AddMembersLine.MessagedLastWeek, line(LocalDateTime.of(2026, 10, 14, 12, 0)), "13 days ago")
        assertEquals(AddMembersLine.MessagedEarlier, line(LocalDateTime.of(2026, 10, 13, 12, 0)), "14 days ago")
        assertEquals(AddMembersLine.MessagedEarlier, AddMembersRules.recency(null, now, zone), "never")
        assertEquals(AddMembersLine.MessagedToday, line(LocalDateTime.of(2026, 10, 27, 13, 0)), "a clock skew ahead")
    }

    @Test
    fun `names join as the artboard writes them and round-trip through the row body`() {
        assertEquals("", AddMembersRules.joinNames(emptyList()), "none")
        assertEquals("Mara", AddMembersRules.joinNames(listOf("Mara")), "one")
        assertEquals("Mara and Jonas", AddMembersRules.joinNames(listOf("Mara", "Jonas")), "two")
        assertEquals("Mara, Dad and Jonas", AddMembersRules.joinNames(listOf("Mara", "Dad", "Jonas")), "three")
        assertEquals("Mara y Jonas", AddMembersRules.joinNames(listOf("Mara", "Jonas"), "y"), "a localized and")
        assertEquals("Mara", AddMembersRules.shortName("Mara Okafor"), "short name")
        val body = AddMembersRules.namesBody(listOf("Mara", "Jonas"))
        assertEquals(listOf("Mara", "Jonas"), AddMembersRules.namesOf(body), "round trip of $body")
        assertTrue(AddMembersRules.namesOf("not json").isEmpty(), "an unreadable body")
        assertTrue(AddMembersRules.namesOf(null).isEmpty(), "no body")
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val UNNAMED = "Unnamed contact"
        const val SELF = "0a000000-0000-4000-8000-00000000000a"
        const val MARA = "0d000000-0000-4000-8000-00000000000d"
        const val JONAS = "0e000000-0000-4000-8000-00000000000e"
        const val DAD = "0f000000-0000-4000-8000-00000000000f"
        const val PRIYA = "01000000-0000-4000-8000-000000000001"
        const val BLOCKED = "02000000-0000-4000-8000-000000000002"
        const val REQUEST = "03000000-0000-4000-8000-000000000003"
    }
}
