package app.msgr.core.username

import java.net.URI
import java.net.URISyntaxException

/**
 * Reads a username share link back (MSGR-31.13-ANDROID): the inverse of [UsernameRules.link], so the camera can tell a
 * scanned `<MSGR_PUBLIC_BASE_URL>/u/<nickname.NN>` apart from any other text. Pure JVM; never fetches anything. Only
 * the exact shape [UsernameRules.link] writes is accepted — https, the base's host and port, the base's path, then
 * `/u/` and one canonical username, with no query or fragment — so a lookalike host or path is not a username link.
 */
object UsernameLinks {
    private const val SEGMENT = "/u/"

    /** The canonical username [link] names under [base], or null when it is not a username link. */
    // detekt ReturnCount: each shape check refuses early; text that fails any of them is simply not a username link.
    @Suppress("ReturnCount")
    fun username(
        link: String,
        base: String,
    ): String? {
        val uri = parse(link.trim()) ?: return null
        val home = parse(base.trimEnd('/')) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.host.equals(home.host, ignoreCase = true) || uri.port != home.port) return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        val prefix = home.rawPath.orEmpty() + SEGMENT
        val path = uri.rawPath ?: return null
        if (!path.startsWith(prefix)) return null
        val name = UsernameRules.canonical(path.removePrefix(prefix))
        return name.takeIf(UsernameRules::isUsername)
    }

    private fun parse(text: String): URI? = try {
        URI(text)
    } catch (_: URISyntaxException) {
        null
    }
}
