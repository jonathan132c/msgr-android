package app.msgr.android.ui.conversation

import android.content.ActivityNotFoundException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import app.msgr.core.conversation.MessageLinks

/**
 * A text message's body with its web links (MSGR-5.10-ANDROID): each http(s) link :core's [MessageLinks] finds is a
 * platform [LinkAnnotation.Url] — underlined in [linkColor], announced and actionable as a link by accessibility
 * services — that opens through the composition's [LocalUriHandler] (the system browser in the app) only when tapped.
 * The rest of the text keeps the enclosing Text's style; the body itself is never rewritten, so Copy and replies still
 * carry the exact text that was sent.
 */
@Composable
internal fun rememberLinkedBody(
    body: String,
    linkColor: Color,
): AnnotatedString {
    // The listener reads the CURRENT handler at tap time, so a remembered string never holds a stale one.
    val uriHandler by rememberUpdatedState(LocalUriHandler.current)
    return remember(body, linkColor) {
        linkedBody(body, linkColor) { link -> openMessageLink(uriHandler, link) }
    }
}

/** [body] with one [LinkAnnotation.Url] per link, each tap going to [onLink]; plain text when there are none. */
internal fun linkedBody(
    body: String,
    linkColor: Color,
    onLink: LinkInteractionListener,
): AnnotatedString {
    val spans = MessageLinks.find(body)
    if (spans.isEmpty()) return AnnotatedString(body)
    val styles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        var at = 0
        spans.forEach { span ->
            append(body, at, span.start)
            withLink(LinkAnnotation.Url(span.url, styles, onLink)) { append(span.url) }
            at = span.end
        }
        append(body, at, body.length)
    }
}

/**
 * Opens a tapped message link. The destination is checked again HERE, at the one outward call, so only a whole
 * http(s) link ever reaches [uriHandler] whatever built the annotation; anything else does nothing. A device with no
 * browser makes the handler throw, which must not crash the conversation. Never logs the URL: it is message content.
 * The handler gets the scheme lowercased ([MessageLinks.openTarget]): Android matches intent-filter schemes
 * case-sensitively, so a typed `HTTPS://` would otherwise miss every browser. The shown and stored body are unchanged.
 */
internal fun openMessageLink(
    uriHandler: UriHandler,
    link: LinkAnnotation,
) {
    val url = (link as? LinkAnnotation.Url)?.url ?: return
    val target = MessageLinks.openTarget(url) ?: return
    try {
        uriHandler.openUri(target)
    } catch (_: IllegalArgumentException) {
        // AndroidUriHandler's "nothing can open this": the tap simply does nothing.
    } catch (_: ActivityNotFoundException) {
        // The same, from a handler that does not wrap startActivity's failure.
    }
}
