package app.msgr.core.username

import app.msgr.core.settings.NumberVisibility
import java.security.MessageDigest
import java.util.Locale

/**
 * The username rules (MSGR-3.9-ANDROID), shared by the client, the Username screen and the New-message sheet. Pure
 * JVM so the nickname check, the lookup hash and the share link are unit-tested without a device.
 *
 * A username is `nickname.NN`: a 3-32 character nickname the user picks and two digits the server assigns, so names
 * cannot be squatted or guessed (the MSGR-2.1-SERVER wire contract).
 */
object UsernameRules {
    /** A valid nickname AFTER case-folding; identical to the server's NICKNAME_PATTERN. */
    private val NICKNAME = Regex("^[a-z_][a-z0-9_]{2,31}$")

    /** A canonical username: a valid nickname, a dot, and the two assigned digits. */
    private val USERNAME = Regex("^[a-z_][a-z0-9_]{2,31}\\.[0-9]{2}$")

    /** How long the server holds a reservation before it lapses (five minutes). */
    const val RESERVATION_TTL_MS: Long = 5L * 60L * 1000L

    private const val MS_PER_SECOND = 1000L
    private const val SECONDS_PER_MINUTE = 60L
    private const val HEX_RADIX = 16
    private const val BYTE_MASK = 0xFF
    private const val HEX_PAD = 0x100

    /** Case-folds [raw] (after trimming) and returns it when it is a valid nickname, else null. */
    fun checkNickname(raw: String): String? = raw.trim().lowercase(Locale.ROOT).takeIf { NICKNAME.matches(it) }

    /** The canonical form of a typed username: trimmed and lower-cased. */
    fun canonical(raw: String): String = raw.trim().lowercase(Locale.ROOT)

    /** True when [value] is already a canonical username (`nickname.NN`). */
    fun isUsername(value: String): Boolean = USERNAME.matches(value)

    /**
     * Lowercase hex of SHA-256 over the UTF-8 bytes of [canonical]: the lookup path segment the server indexes, so
     * the username itself never travels in a URL. A digest, not protocol cryptography.
     */
    fun hashHex(canonical: String): String = MessageDigest
        .getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> ((byte.toInt() and BYTE_MASK) + HEX_PAD).toString(HEX_RADIX).substring(1) }

    /** The two assigned digits of [username] ("42" for "rowan.42"). */
    fun discriminator(username: String): String = username.substringAfterLast('.')

    /** The nickname part of [username] ("rowan" for "rowan.42"). */
    fun nickname(username: String): String = username.substringBeforeLast('.')

    /** The shareable link: `<base>/u/<username>`, with any trailing slash on [base] dropped. */
    fun link(
        base: String,
        username: String,
    ): String = base.trimEnd('/') + "/u/" + username

    /**
     * The text "Share link" hands to the share sheet. It is exactly [link]: the device never stores the phone number,
     * so nothing else could be appended, and [NumberVisibility.includeNumberInShares] is the gate any later number
     * attachment must pass — with [NumberVisibility.Nobody] (the default) the share is the link only.
     */
    // The visibility is the explicit gate even though no number is attached in either case today.
    @Suppress("UNUSED_PARAMETER", "UnusedParameter")
    fun shareText(
        link: String,
        visibility: NumberVisibility,
    ): String = link

    /** The reservation countdown as "m:ss", clamped at "0:00". */
    fun countdownLabel(remainingMs: Long): String {
        val seconds = (remainingMs.coerceAtLeast(0L) + MS_PER_SECOND - 1) / MS_PER_SECOND
        val minutes = seconds / SECONDS_PER_MINUTE
        val rest = seconds % SECONDS_PER_MINUTE
        return "$minutes:${rest.toString().padStart(2, '0')}"
    }
}
