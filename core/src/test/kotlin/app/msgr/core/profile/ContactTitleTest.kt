package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-2.8-ANDROID AC1's fallback order: decrypted name, then username, then number, then the account id. */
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
            val title = ContactTitle.of(ACI, input.first, input.second, input.third)
            assertEquals(expected, title, "title for $input")
        }
    }

    @Test
    fun `blank values count as absent`() {
        assertEquals("ada.07", ContactTitle.of(ACI, "  ", "ada.07", null), "blank name")
        assertEquals(ACI, ContactTitle.of(ACI, "", "", ""), "all blank")
    }

    private companion object {
        const val ACI = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
    }
}
