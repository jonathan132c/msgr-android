package app.msgr.core.profile

/**
 * The ONE display-name rule for a contact (MSGR-2.8-ANDROID AC1, extended by MSGR-2.11-ANDROID and MSGR-18.4-ANDROID):
 * the private nickname this account gave them, else the name their profile key opened, else the username they were
 * found by, else the name the device's address book gives them, else [UNKNOWN] — an account id or a phone number is
 * never a title. Every surface (chat list, conversation header, contact profile, Find contacts, calls, notifications,
 * group member rows, the safety-number copy) reads a title made here, so no screen keeps a fallback of its own.
 *
 * MSGR-18.4-ANDROID's precedence is nickname, profile name, username, Unknown; the address-book name (MSGR-2.11, a name
 * the user's own address book holds — neither an aci nor a number) stays just before Unknown, as the repo's
 * READ_CONTACTS contract promises it titles a match with no profile name or username.
 */
object ContactTitle {
    /** The title of a contact nothing human-readable is known about. */
    const val UNKNOWN = "Unknown"

    /** The title from what is known; blank values count as absent. */
    fun of(
        name: String?,
        username: String?,
        contactName: String? = null,
        nickname: String? = null,
    ): String = listOf(nickname, name, username, contactName).firstOrNull { !it.isNullOrBlank() }?.trim() ?: UNKNOWN

    /**
     * The first name a label like "Block Mara" uses (MSGR-18.1-ANDROID): the first whitespace-delimited word of a
     * [title] made by [of], or the whole trimmed title when it is a single word (a username, a nickname) — so the label
     * is never blank while the title is not, and never a fallback the title itself did not show.
     */
    fun firstName(title: String): String = title.trim().split(WHITESPACE, limit = 2).first()

    private val WHITESPACE = Regex("\\s+")
}
