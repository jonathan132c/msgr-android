package app.msgr.core.profile

/**
 * The ONE display-name rule for a contact (MSGR-2.8-ANDROID AC1): the name their profile key opened, else the
 * username they were found by, else the number discovery matched, else the account id — so a device without the key
 * shows the username or number fallback and never anything the profile ciphertext would have hidden.
 */
object ContactTitle {
    /** The title for [aci] from what is known; blank values count as absent. */
    fun of(
        aci: String,
        name: String?,
        username: String?,
        e164: String?,
    ): String = listOf(name, username, e164).firstOrNull { !it.isNullOrBlank() }?.trim() ?: aci
}
