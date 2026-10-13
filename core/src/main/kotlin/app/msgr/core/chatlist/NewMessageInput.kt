package app.msgr.core.chatlist

import java.util.Locale

/** What the "New message" sheet's one field was read as (MSGR-3.5-ANDROID). */
sealed interface NewMessageTarget {
    /** A raw account id (a UUID), lower-cased; development builds open it directly. */
    data class Aci(
        val aci: String,
    ) : NewMessageTarget

    /** An E.164 number ("+" then 7–15 digits); resolving it to an account needs the server. */
    data class PhoneNumber(
        val e164: String,
    ) : NewMessageTarget

    /**
     * Anything else without spaces; resolved to an account through UsernameClient.resolve (MSGR-3.9-ANDROID), which
     * answers "nobody" for anything that is not a `nickname.NN` username.
     */
    data class Username(
        val username: String,
    ) : NewMessageTarget

    /** Blank or containing spaces: nothing to look up. */
    data object Invalid : NewMessageTarget
}

/** Classifies the New-message field. Pure JVM so the rule is unit-tested; resolution happens elsewhere. */
object NewMessageInput {
    private val ACI = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val E164 = Regex("^\\+[1-9][0-9]{6,14}$")
    private val NUMBER_SEPARATORS = Regex("[\\s().-]")
    private val WHITESPACE = Regex("\\s")

    /** Reads [raw] as an ACI, an E.164 number (separators ignored), a username, or [NewMessageTarget.Invalid]. */
    fun parse(raw: String): NewMessageTarget {
        val trimmed = raw.trim()
        val digits = trimmed.replace(NUMBER_SEPARATORS, "")
        return when {
            trimmed.isEmpty() -> NewMessageTarget.Invalid
            ACI.matches(trimmed) -> NewMessageTarget.Aci(trimmed.lowercase(Locale.ROOT))
            E164.matches(digits) -> NewMessageTarget.PhoneNumber(digits)
            WHITESPACE.containsMatchIn(trimmed) -> NewMessageTarget.Invalid
            else -> NewMessageTarget.Username(trimmed.removePrefix("@"))
        }
    }
}
