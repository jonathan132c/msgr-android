package app.msgr.core.profile

/**
 * The ONE display-name rule for a contact (MSGR-2.8-ANDROID AC1, extended by MSGR-2.11-ANDROID): the name their
 * profile key opened, else the username they were found by, else the name the device's address book gives them, else
 * the number discovery matched, else the account id — so a device without the key shows a human fallback before a
 * number, and never anything the profile ciphertext would have hidden. Every surface (chat list, conversation header,
 * Find contacts, calls, notifications) reads a title made here, so no screen keeps a weaker fallback of its own.
 */
object ContactTitle {
    /** The title for [aci] from what is known; blank values count as absent. */
    fun of(
        aci: String,
        name: String?,
        username: String?,
        contactName: String?,
        e164: String?,
    ): String = listOf(name, username, contactName, e164).firstOrNull { !it.isNullOrBlank() }?.trim() ?: aci

    /**
     * The first name a label like "Block Mara" uses (MSGR-18.1-ANDROID): the first whitespace-delimited word of a
     * [title] made by [of], or the whole trimmed title when it is a single word (a username, a number, an aci) — so the
     * label is never blank while the title is not, and never a fallback the title itself did not show.
     */
    fun firstName(title: String): String = title.trim().split(WHITESPACE, limit = 2).first()

    private val WHITESPACE = Regex("\\s+")
}
