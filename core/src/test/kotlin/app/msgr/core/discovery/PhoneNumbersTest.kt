package app.msgr.core.discovery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** E.164 normalization as msgr-server's normalizeE164 does it, plus the national-format seam (MSGR-2.8-ANDROID). */
class PhoneNumbersTest {
    @Test
    fun `separators are stripped and 00 becomes plus, exactly like the server`() {
        val cases =
            mapOf(
                "+1 (555) 555-0100" to "+15555550100",
                "+44 20.7946.0958" to "+442079460958",
                "0044 20 7946 0958" to "+442079460958",
                "+49 30 123456" to "+4930123456",
                "+15555550100" to "+15555550100",
            )

        cases.forEach { (raw, expected) ->
            assertEquals(expected, PhoneNumbers.normalize(raw), "normalize('$raw')")
        }
    }

    @Test
    fun `invalid input is dropped, never thrown`() {
        listOf("", "+0123456789", "+12345", "+1234567890123456", "call me", "555-0100", "+1 555 CALL NOW").forEach {
            assertEquals(null, PhoneNumbers.normalize(it), "normalize('$it')")
        }
    }

    @Test
    fun `a national number goes through the injected normalizer and its output is checked again`() {
        val seen = mutableListOf<String>()
        val national: (String) -> String? = {
            seen += it
            if (it == "020 7946 0958") "+44 20 7946 0958" else "+0 bogus"
        }

        assertEquals("+442079460958", PhoneNumbers.normalize("020 7946 0958", national), "national number")
        assertEquals(null, PhoneNumbers.normalize("12", national), "normalizer output that is not E.164")
        assertEquals(null, PhoneNumbers.normalize("12") { null }, "normalizer that gives up")
        assertEquals(listOf("020 7946 0958", "12"), seen, "normalizer inputs")
    }
}
