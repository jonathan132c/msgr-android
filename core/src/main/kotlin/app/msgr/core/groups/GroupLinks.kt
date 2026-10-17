package app.msgr.core.groups

import app.msgr.core.content.AttachmentPointer
import java.net.URI
import java.net.URISyntaxException

/**
 * Group invite links (MSGR-6.2-ANDROID): the shareable `<MSGR_PUBLIC_BASE_URL>/g/<linkId>` (an App Link) and the
 * in-app `msgr://g/<linkId>`. Pure JVM, so the one parser :app's intent handler delegates to is unit-tested. A link
 * id goes into an authenticated request path (POST /groups/join/{linkId}), so only a safe path segment is accepted.
 */
object GroupLinks {
    /** The in-app scheme. */
    const val SCHEME = "msgr"

    /** The path segment (and, for [SCHEME], the host) that names a group invite. */
    const val SEGMENT = "g"

    /** The shareable link for [linkId]: `<base>/g/<linkId>`, with any trailing slash on [base] dropped. */
    fun shareUrl(
        base: String,
        linkId: String,
    ): String = "${base.trimEnd('/')}/$SEGMENT/$linkId"

    /**
     * The link id [link] invites to, or null when it is not a group invite: `https://<host of [base]>/g/<id>` (any
     * path prefix of [base] included) or `msgr://g/<id>`, with exactly one safe id segment and nothing after it.
     */
    // detekt ReturnCount: each shape check refuses early; a link that fails any of them is simply not an invite.
    @Suppress("ReturnCount")
    fun linkId(
        link: String,
        base: String,
    ): String? {
        val uri = parse(link) ?: return null
        val id =
            when (uri.scheme?.lowercase()) {
                SCHEME -> if (uri.host == SEGMENT) uri.rawPath?.removePrefix("/") else null
                "https" -> {
                    val home = parse(base.trimEnd('/')) ?: return null
                    if (!uri.host.equals(home.host, ignoreCase = true) || uri.port != home.port) return null
                    uri.rawPath?.removePrefix(home.rawPath.orEmpty() + "/$SEGMENT/")?.takeIf { it != uri.rawPath }
                }
                else -> null
            } ?: return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        return id.takeIf(AttachmentPointer::isSafeId)
    }

    private fun parse(text: String): URI? = try {
        URI(text)
    } catch (_: URISyntaxException) {
        null
    }
}
