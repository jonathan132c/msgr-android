package app.msgr.android.share

import app.msgr.android.ui.share.shareTargets
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Modifier

/**
 * MSGR-28.3-ANDROID: the share entry point's validation rule ([ShareIntake]) and the single-owner handoff
 * ([PendingShare]) — one share waits, a newer one replaces it, a pick hands it to exactly one conversation exactly
 * once, and the entry point has no file or stream API through which it could write a plaintext copy. MSGR-28.2-ANDROID:
 * a direct-share request rides on the same share, unchosen until the shell checks it. MSGR-11.205-ANDROID: an image is
 * accepted only with the sender's read grant.
 */
class PendingShareTest {
    @AfterEach
    fun clear() {
        PendingShare.share.value?.let(PendingShare::consume)
    }

    @Test
    fun `plain text and a URL shared as text are accepted unchanged`() {
        val text = ShareIntake.classify(SEND, "text/plain", "  hello\nthere ", null, streamGranted = false)
        val charset = "text/plain; charset=UTF-8"
        val url = ShareIntake.classify(SEND, charset, "https://example.test/x", null, streamGranted = false)
        val flagged = ShareIntake.classify(SEND, "text/plain", "hi", null, streamGranted = true)

        assertEquals("  hello\nthere ", (text as? ShareIntake.Kind.Text)?.text, "text kept byte for byte")
        assertEquals("https://example.test/x", (url as? ShareIntake.Kind.Text)?.text, "url")
        assertEquals("hi", (flagged as? ShareIntake.Kind.Text)?.text, "text ignores the stream grant")
    }

    @Test
    fun `an image with a granted content stream is accepted`() {
        val kind = ShareIntake.classify(SEND, "image/jpeg", null, "content", streamGranted = true)

        assertSame(ShareIntake.Kind.Image, kind, "image/jpeg + granted content:")
        val upper = ShareIntake.classify(SEND, "IMAGE/PNG", null, "content", streamGranted = true)
        assertSame(ShareIntake.Kind.Image, upper, "case")
    }

    @Test
    fun `an image whose content stream the sender did not grant is refused`() {
        // MSGR-11.205-ANDROID: no FLAG_GRANT_READ_URI_PERMISSION means msgr would read it with its own permissions.
        val kind = ShareIntake.classify(SEND, "image/jpeg", null, "content", streamGranted = false)

        assertNull(kind, "ungranted image accepted: $kind")
    }

    @Test
    fun `every other shape is refused`() {
        val tooLong = "a".repeat(ShareIntake.MAX_TEXT_CHARS + 1)
        val multiple = "android.intent.action.SEND_MULTIPLE"

        // Every case carries a read grant, so none is refused for lacking one.
        fun classify(
            action: String?,
            type: String?,
            text: String?,
            scheme: String?,
        ) = ShareIntake.classify(action, type, text, scheme, streamGranted = true)

        val refused =
            mapOf(
                "blank text" to classify(SEND, "text/plain", "  \n", null),
                "no text" to classify(SEND, "text/plain", null, null),
                "text too long" to classify(SEND, "text/plain", tooLong, null),
                "file stream" to classify(SEND, "image/jpeg", null, "file"),
                "http stream" to classify(SEND, "image/jpeg", null, "https"),
                "no stream" to classify(SEND, "image/jpeg", "caption", null),
                "no type" to classify(SEND, null, "hi", null),
                "video" to classify(SEND, "video/mp4", null, "content"),
                "html" to classify(SEND, "text/html", "<b>hi</b>", null),
                "view action" to classify("android.intent.action.VIEW", "text/plain", "hi", null),
                "send multiple" to classify(multiple, "image/*", null, "content"),
                "no action" to classify(null, "text/plain", "hi", null),
            ).filterValues { it != null }

        assertTrue(refused.isEmpty(), "accepted: ${refused.keys}")
        val longest = classify(SEND, "text/plain", "a".repeat(ShareIntake.MAX_TEXT_CHARS), null)
        assertTrue(longest is ShareIntake.Kind.Text, "text of exactly the limit: $longest")
    }

    @Test
    fun `a picked conversation takes the share exactly once and no other conversation does`() {
        PendingShare.offer(PendingShare.Content.Text("hello"))
        val share = checkNotNull(PendingShare.share.value)

        assertNull(PendingShare.take(MARA), "taken before any pick")
        assertTrue(PendingShare.choose(share, MARA), "pick")
        assertNull(PendingShare.take(JONAS), "another conversation took it")
        val taken = PendingShare.take(MARA)

        assertEquals("hello", (taken as? PendingShare.Content.Text)?.text, "taken by Mara")
        assertNull(PendingShare.take(MARA), "taken twice")
        assertNull(PendingShare.share.value, "still waiting")
    }

    @Test
    fun `a newer share replaces one still waiting, and the stale one can be neither picked nor dismissed`() {
        PendingShare.offer(PendingShare.Content.Text("first"))
        val first = checkNotNull(PendingShare.share.value)
        PendingShare.offer(PendingShare.Content.Text("second"))
        val second = checkNotNull(PendingShare.share.value)

        assertFalse(PendingShare.choose(first, MARA), "the replaced share was picked")
        PendingShare.consume(first)
        assertSame(second, PendingShare.share.value, "dismissing the stale share dropped the newer one")
        assertTrue(PendingShare.choose(second, MARA), "newer pick")
        assertEquals("second", (PendingShare.take(MARA) as? PendingShare.Content.Text)?.text, "taken")
    }

    @Test
    fun `dismissing the picker drops the share`() {
        PendingShare.offer(PendingShare.Content.Text("never mind"))
        val share = checkNotNull(PendingShare.share.value)

        PendingShare.consume(share)

        assertNull(PendingShare.share.value, "share after dismiss")
        assertFalse(PendingShare.choose(share, MARA), "a dismissed share was picked")
    }

    @Test
    fun `a direct-share request is carried unchosen and hands over like a pick`() {
        PendingShare.offer(PendingShare.Content.Text("direct"), requestedConversationId = MARA)
        val share = checkNotNull(PendingShare.share.value)

        assertEquals(MARA, share.requestedConversationId, "requested")
        assertNull(PendingShare.take(MARA), "taken before the shell chose the requested conversation")
        assertTrue(PendingShare.choose(share, MARA), "choose")
        assertEquals("direct", (PendingShare.take(MARA) as? PendingShare.Content.Text)?.text, "taken")
        assertNull(PendingShare.share.value, "still waiting")
    }

    @Test
    fun `a newer plain share replaces a direct-share request`() {
        PendingShare.offer(PendingShare.Content.Text("direct"), requestedConversationId = MARA)
        val direct = checkNotNull(PendingShare.share.value)
        PendingShare.offer(PendingShare.Content.Text("plain"))

        assertNull(PendingShare.share.value?.requestedConversationId, "requested after replacement")
        assertFalse(PendingShare.choose(direct, MARA), "the replaced direct share was chosen")
    }

    @Test
    fun `the shared text never reaches a log line by toString`() {
        PendingShare.offer(PendingShare.Content.Text(SECRET))

        val printed = PendingShare.share.value.toString()

        assertFalse(SECRET in printed, "printed: $printed")
    }

    @Test
    fun `the entry point has no file or stream API through which it could keep a copy`() {
        val types = listOf(PendingShare::class.java, PendingShare.Share::class.java, ShareIntake::class.java)
        val forbidden =
            setOf(File::class.java, InputStream::class.java, OutputStream::class.java, ByteArray::class.java)
        val exposed =
            types.flatMap { type ->
                type.declaredMethods
                    .filter { Modifier.isPublic(it.modifiers) }
                    .filter { method -> (method.parameterTypes.toList() + method.returnType).any { it in forbidden } }
                    .map { "${type.simpleName}.${it.name}" }
            }

        assertTrue(exposed.isEmpty(), "file/stream API: $exposed")
    }

    @Test
    fun `the picker offers every chat but blocked ones and unanswered requests`() {
        val rows =
            listOf(
                ConversationRow(id = "mara", title = "Mara"),
                ConversationRow(id = "group", kind = ConversationKind.Group, title = "Family"),
                ConversationRow(id = "blocked", title = "Blocked", blocked = true),
                ConversationRow(id = "request", title = "Stranger", request = true),
                ConversationRow(id = "self", kind = ConversationKind.Self),
            )

        assertEquals(listOf("mara", "group", "self"), shareTargets(rows).map { it.id }, "targets in order")
    }

    private companion object {
        const val SEND = "android.intent.action.SEND"
        const val MARA = "c-mara"
        const val JONAS = "c-jonas"
        const val SECRET = "the shared secret text"
    }
}
