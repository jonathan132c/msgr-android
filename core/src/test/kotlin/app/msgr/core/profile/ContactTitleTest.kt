package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * The displayed-name order (MSGR-18.4-ANDROID, extending MSGR-2.8-ANDROID AC1 and MSGR-2.11-ANDROID AC1): the private
 * nickname, then the decrypted profile name, then the username, then the address-book name, then "Unknown" — never a
 * phone number or an account id (MSGR-18.4 replaced the old number and aci fallbacks; MSGR-2.11's address-book name is
 * kept before Unknown).
 */
class ContactTitleTest {
    @Test
    fun `the nickname wins, then the profile name, then the username, then the contact name, then Unknown`() {
        assertEquals("Mars", ContactTitle.of("Mara Okafor", "mara.42", BOOK, "Mars"), "everything known")
        assertEquals("Mara Okafor", ContactTitle.of("Mara Okafor", "mara.42", BOOK, null), "no nickname")
        assertEquals("mara.42", ContactTitle.of(null, "mara.42", BOOK, null), "no nickname or profile name")
        assertEquals(BOOK, ContactTitle.of(null, null, BOOK, null), "only the address-book name")
        assertEquals(ContactTitle.UNKNOWN, ContactTitle.of(null, null, null, null), "nothing known")
    }

    @Test
    fun `blank values count as absent and the result is trimmed`() {
        assertEquals("ada.07", ContactTitle.of("  ", "ada.07", null, " "), "blank name and nickname")
        assertEquals(ContactTitle.UNKNOWN, ContactTitle.of("", "", "", ""), "all blank")
        assertEquals("Mars", ContactTitle.of("Mara", null, null, "  Mars "), "nickname trimmed")
        assertEquals(BOOK, ContactTitle.of(null, null, "  Ada Lovelace ", null), "contact name trimmed")
    }

    /** MSGR-18.4-ANDROID: whatever is known, a phone number or an aci is never the title. */
    @Test
    fun `a contact known only by number and aci is Unknown, never the number or the aci`() {
        val profile = ContactProfile(ACI, e164 = NUMBER)

        assertEquals(ContactTitle.UNKNOWN, profile.title, "title ${profile.title}")
        assertFalse(NUMBER in profile.title || ACI in profile.title, "leaked ${profile.title}")
    }

    /** Every presence combination of the four sources: the first present wins; Unknown only when none is. */
    @Test
    fun `while any name source exists the title is the first present one`() {
        // Each of the 16 presence combinations of (nickname, name, username, contactName), as the bits of 0..15.
        (0 until COMBINATIONS).forEach { bits ->
            val nickname = "Mars".takeIf { bits and NICKNAME_BIT != 0 }
            val name = "Ada".takeIf { bits and NAME_BIT != 0 }
            val username = "ada.07".takeIf { bits and USERNAME_BIT != 0 }
            val book = BOOK.takeIf { bits and BOOK_BIT != 0 }
            val expected = nickname ?: name ?: username ?: book ?: ContactTitle.UNKNOWN
            val row = "nickname=$nickname name=$name username=$username contactName=$book"

            assertEquals(expected, ContactTitle.of(name, username, book, nickname), row)
        }
    }

    @Test
    fun `a contact profile's title reads its nickname and contact name through the one rule`() {
        val booked = ContactProfile(ACI, e164 = NUMBER, contactName = BOOK)
        val nicknamed = ContactProfile(ACI, name = "Mara Okafor", nickname = "Mars")

        assertEquals(BOOK, booked.title, "title ${booked.title}")
        assertEquals("Mars", nicknamed.title, "nicknamed title ${nicknamed.title}")
        assertEquals("Mara Okafor", nicknamed.titleWithoutNickname, "without the nickname")
        assertEquals("ContactProfile(key=false, name=true)", nicknamed.toString(), "toString must carry flags only")
    }

    @Test
    fun `nickname identity copy selects the trimmed profile name then the username`() {
        val profile =
            ContactProfile(ACI, name = "  Mara Okafor  ", username = "mara.42", contactName = BOOK, nickname = "Mars")
        val username = profile.copy(name = " \t ", username = "  mara.42  ")
        val nullName = username.copy(name = null)

        assertEquals("Mara Okafor", profile.nicknameIdentityName, "identity ${profile.nicknameIdentityName}")
        assertEquals("mara.42", username.nicknameIdentityName, "identity ${username.nicknameIdentityName}")
        assertEquals("mara.42", nullName.nicknameIdentityName, "identity ${nullName.nicknameIdentityName}")
        assertEquals("Mars", profile.title, "display title ${profile.title}")
        assertEquals("Mara Okafor", profile.titleWithoutNickname, "preview title ${profile.titleWithoutNickname}")
    }

    @Test
    fun `nickname identity is explicitly absent for null empty and whitespace names regardless of other titles`() {
        listOf(null, "", " \t\n ").forEach { name ->
            listOf(null, "", " \t\n ").forEach { username ->
                val profile =
                    ContactProfile(ACI, name = name, username = username, contactName = BOOK, nickname = "Mars")

                assertEquals(null, profile.nicknameIdentityName, "identity ${profile.nicknameIdentityName}")
                assertEquals("Mars", profile.title, "display title ${profile.title}")
                assertEquals(BOOK, profile.titleWithoutNickname, "preview title ${profile.titleWithoutNickname}")
            }
        }
        val unknown = ContactProfile(ACI, e164 = NUMBER, nickname = "Mars")
        assertEquals(null, unknown.nicknameIdentityName, "identity ${unknown.nicknameIdentityName}")
        assertEquals(ContactTitle.UNKNOWN, unknown.titleWithoutNickname, "preview ${unknown.titleWithoutNickname}")
    }

    @Test
    fun `a supplied profile name equal to Unknown remains a known nickname identity`() {
        val profile = ContactProfile(ACI, name = "Unknown", username = "mara.42", nickname = "Mars")

        assertEquals("Unknown", profile.nicknameIdentityName, "identity ${profile.nicknameIdentityName}")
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
    fun `a single-word title is its own first name, never blank`() {
        val username = ContactTitle.firstName(ContactTitle.of(null, "mara.42"))
        val nickname = ContactTitle.firstName(ContactTitle.of("Mara Okafor", null, null, "Mars"))
        val unknown = ContactTitle.firstName(ContactTitle.of(null, null))
        val book = ContactTitle.firstName(ContactTitle.of(null, null, BOOK))

        assertEquals("mara.42", username, "username title: '$username'")
        assertEquals("Mars", nickname, "nickname title: '$nickname'")
        assertEquals(ContactTitle.UNKNOWN, unknown, "unknown title: '$unknown'")
        assertEquals("Ada", book, "address-book title: '$book'")
    }

    private companion object {
        const val ACI = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val NUMBER = "+15555550100"
        const val BOOK = "Ada Lovelace"
        const val COMBINATIONS = 16
        const val NICKNAME_BIT = 1
        const val NAME_BIT = 2
        const val USERNAME_BIT = 4
        const val BOOK_BIT = 8
    }
}
