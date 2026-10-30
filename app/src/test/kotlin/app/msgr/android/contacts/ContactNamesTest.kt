package app.msgr.android.contacts

import app.msgr.android.db.DiscoveredRecord
import app.msgr.core.discovery.DiscoveredContact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * MSGR-2.11-ANDROID: the join from a discovery run's matches back to the address book's names — each match gets the
 * name its OWN number has, keyed after the same E.164 normalization discovery used, and nothing leaks into a log line.
 */
class ContactNamesTest {
    /** A stand-in for PhoneNumberUtils in region US: a 10-digit national number becomes +1 and its digits. */
    private val national: (String) -> String? = { raw ->
        raw.filter(Char::isDigit).takeIf { it.length == 10 }?.let { "+1$it" }
    }

    @Test
    fun `a match gets the address-book name of its own number`() {
        val entries = listOf(PhoneEntry(ADA_NUMBER, "Ada Lovelace"), PhoneEntry(BOB_NUMBER, "Charles Babbage"))
        val matches = listOf(DiscoveredContact(ADA, ADA_NUMBER), DiscoveredContact(BOB, BOB_NUMBER))

        val records = ContactNames.join(matches, ContactNames.byE164(entries, national))

        val expected =
            listOf(
                DiscoveredRecord(ADA, ADA_NUMBER, "Ada Lovelace"),
                DiscoveredRecord(BOB, BOB_NUMBER, "Charles Babbage"),
            )
        assertEquals(expected, records, "records $records")
    }

    @Test
    fun `a national-format book number joins the E164 match discovery returned`() {
        val entries = listOf(PhoneEntry("(555) 555-0100", "Ada Lovelace"))

        val names = ContactNames.byE164(entries, national)
        val records = ContactNames.join(listOf(DiscoveredContact(ADA, ADA_NUMBER)), names)

        assertEquals(mapOf(ADA_NUMBER to "Ada Lovelace"), names, "names keyed by E.164")
        assertEquals("Ada Lovelace", records.single().contactName, "joined name ${records.single()}")
    }

    @Test
    fun `a match whose number has no name gets null, never another contact's name`() {
        val entries = listOf(PhoneEntry(ADA_NUMBER, "Ada Lovelace"), PhoneEntry(BOB_NUMBER, null))
        val matches = listOf(DiscoveredContact(BOB, BOB_NUMBER), DiscoveredContact(EVE, "+15555550199"))

        val records = ContactNames.join(matches, ContactNames.byE164(entries, national))

        assertEquals(listOf(null, null), records.map { it.contactName }, "names for unnamed matches $records")
    }

    @Test
    fun `blank names count as absent and the first named card for a number wins, trimmed`() {
        val entries =
            listOf(
                PhoneEntry(ADA_NUMBER, "   "),
                PhoneEntry("+1 555 555 0100", " Ada Lovelace "),
                PhoneEntry(ADA_NUMBER, "Ada (work)"),
            )

        val names = ContactNames.byE164(entries, national)

        assertEquals(mapOf(ADA_NUMBER to "Ada Lovelace"), names, "names $names")
    }

    @Test
    fun `a number that does not normalize is dropped`() {
        val names = ContactNames.byE164(listOf(PhoneEntry("12", "Short Code")), national)

        assertEquals(emptyMap<String, String>(), names, "names $names")
    }

    @Test
    fun `entries and records print flags only`() {
        val values = listOf(PhoneEntry(ADA_NUMBER, "Ada Lovelace"), DiscoveredRecord(ADA, ADA_NUMBER, "Ada Lovelace"))

        val printed = values.joinToString()

        assertFalse("Ada" in printed || "555" in printed, "a name or number reached toString: $printed")
    }

    private companion object {
        const val ADA = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val BOB = "9d8c7b6a-5f4e-4d3c-8b2a-1f0e9d8c7b6a"
        const val EVE = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val ADA_NUMBER = "+15555550100"
        const val BOB_NUMBER = "+15555550101"
    }
}
