package app.msgr.core.discovery

/**
 * Address-book numbers to E.164 (MSGR-2.8-ANDROID), the same way msgr-server's normalizeE164 does
 * (src/registration/e164.ts): strip spaces, hyphens, dots and parentheses, map a leading international "00" to "+",
 * then require `+` and 7-15 digits. A number written in national format has no country code, so it is handed to the
 * injected national normaliser (:app passes PhoneNumberUtils.formatNumberToE164 with the device's region) and its
 * output is checked again. Anything still not E.164 is dropped — never thrown and never logged, because a rejected
 * string is still somebody's phone number.
 */
object PhoneNumbers {
    /** The server's E164_PATTERN: '+', a non-zero country-code digit, then 6 to 14 more digits. */
    val E164: Regex = Regex("^\\+[1-9]\\d{6,14}$")

    // The server's separators, plus the no-break spaces a contact card can carry (Kotlin's \s does not match them).
    private val SEPARATORS = Regex("[\\s\\-.()\\u00A0\\u202F]")

    /** [raw] as E.164, or null when neither the direct rules nor [national] make it one. */
    fun normalize(
        raw: String,
        national: (String) -> String? = { null },
    ): String? {
        val direct = strip(raw)
        val candidate = if (E164.matches(direct)) direct else national(raw)?.let(::strip)
        return candidate?.takeIf { E164.matches(it) }
    }

    private fun strip(value: String): String {
        val candidate = value.replace(SEPARATORS, "")
        return if (candidate.startsWith("00")) "+" + candidate.substring(2) else candidate
    }
}
