package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * The fallback order: decrypted name, then username (MSGR-2.8-ANDROID AC1), then the address-book name
 * (MSGR-2.11-ANDROID AC1), then number, then the account id.
 */
class ContactTitleTest {
    @Test
    fun `the decrypted name wins, then the username, then the number, then the aci`() {
        val cases =
            listOf(
                Triple("Ada", "ada.07", "+15555550100") to "Ada",
                Triple(null, "ada.07", "+15555550100") to "ada.07",
                Triple(null, null, "+15555550100") to "+15555550100",
                Triple(null, null, null) to ACI,
            )

        cases.forEach { (input, expected) ->
            val title = ContactTitle.of(ACI, input.first, input.second, contactName = null, e164 = input.third)
            assertEquals(expected, title, "title for $input")
        }
    }

    @Test
    fun `blank values count as absent`() {
        assertEquals("ada.07", ContactTitle.of(ACI, "  ", "ada.07", null, null), "blank name")
        assertEquals(ACI, ContactTitle.of(ACI, "", "", "", ""), "all blank")
        assertEquals(NUMBER, ContactTitle.of(ACI, null, null, " \t", NUMBER), "blank contact name")
    }

    /** MSGR-2.11-ANDROID AC1: profile name, then username, then the device contact name — each beats what follows. */
    @Test
    fun `the profile name beats the username, which beats the device contact name`() {
        val all = ContactTitle.of(ACI, "Ada", "ada.07", BOOK, NUMBER)
        val noName = ContactTitle.of(ACI, null, "ada.07", BOOK, NUMBER)
        val bookOnly = ContactTitle.of(ACI, null, null, BOOK, NUMBER)

        assertEquals("Ada", all, "all sources present: $all")
        assertEquals("ada.07", noName, "no profile name: $noName")
        assertEquals(BOOK, bookOnly, "no profile name, no username: $bookOnly")
    }

    /** The reported bug: a contact with no profile and no username reads as their address-book name, not a number. */
    @Test
    fun `a contact added from the address book with no profile or username is titled by their contact name`() {
        val title = ContactTitle.of(ACI, name = null, username = null, contactName = BOOK, e164 = NUMBER)

        assertEquals(BOOK, title, "title $title")
        assertNotEquals(NUMBER, title, "fell through to the number")
        assertNotEquals(ACI, title, "fell through to the account id")
    }

    @Test
    fun `the contact name is trimmed like every other source`() {
        val title = ContactTitle.of(ACI, null, null, "  Ada Lovelace ", NUMBER)

        assertEquals(BOOK, title, "title '$title'")
    }

    /**
     * MSGR-2.11-ANDROID AC2: every presence combination of (name, username, contactName) — while any one exists the
     * first present wins, and only the all-absent row may fall back to the number (or, without one, the account id).
     */
    @Test
    fun `while any of the three name sources exists the title is the first present one, never a number or the aci`() {
        val booleans = listOf(false, true)
        for (hasName in booleans) {
            for (hasUsername in booleans) {
                for (hasBook in booleans) {
                    val name = "Ada".takeIf { hasName }
                    val username = "ada.07".takeIf { hasUsername }
                    val book = BOOK.takeIf { hasBook }
                    val expected = name ?: username ?: book
                    val row = "name=$hasName username=$hasUsername contactName=$hasBook"

                    assertEquals(expected ?: NUMBER, ContactTitle.of(ACI, name, username, book, NUMBER), row)
                    assertEquals(expected ?: ACI, ContactTitle.of(ACI, name, username, book, null), "$row, no number")
                }
            }
        }
    }

    @Test
    fun `a contact profile's title reads its contact name through the one rule`() {
        val profile = ContactProfile(ACI, e164 = NUMBER, contactName = BOOK)

        assertEquals(BOOK, profile.title, "title ${profile.title}")
        assertEquals("ContactProfile(key=false, name=false)", profile.toString(), "toString must carry flags only")
    }

    /** MSGR-18.1-ANDROID: the contact profile's "Block <first name>" label reads the title's first word. */
    @Test
    fun `the first name is the title's first word`() {
        val cases =
            listOf(
                "Mara Lindqvist" to "Mara",
                "  Ada   Lovelace King " to "Ada",
                "Jonas\tBerg" to "Jonas",
                "Mara" to "Mara",
            )

        cases.forEach { (title, expected) ->
            val first = ContactTitle.firstName(title)
            assertEquals(expected, first, "first name of '$title' was '$first'")
        }
    }

    @Test
    fun `a single-word fallback title is its own first name, never blank`() {
        val username = ContactTitle.firstName(ContactTitle.of(ACI, null, "mara.42", null, NUMBER))
        val number = ContactTitle.firstName(ContactTitle.of(ACI, null, null, null, NUMBER))
        val aci = ContactTitle.firstName(ContactTitle.of(ACI, null, null, null, null))
        val book = ContactTitle.firstName(ContactTitle.of(ACI, null, null, BOOK, NUMBER))

        assertEquals("mara.42", username, "username title: '$username'")
        assertEquals(NUMBER, number, "number title: '$number'")
        assertEquals(ACI, aci, "aci title: '$aci'")
        assertEquals("Ada", book, "address-book title: '$book'")
    }

    private companion object {
        const val ACI = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val NUMBER = "+15555550100"
        const val BOOK = "Ada Lovelace"
    }
}
