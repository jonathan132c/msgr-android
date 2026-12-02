package app.msgr.android.share

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutManagerCompat
import app.msgr.android.log.MsgrLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * The ONE owner of content shared into msgr from another app's share sheet (MSGR-28.3-ANDROID): MainActivity [offer]s
 * the ACTION_SEND intent, the chat shell asks which conversation once it is on screen (after any app-lock unlock) and
 * [choose]s one, and that conversation's route [take]s the content into its composer — text into the field, a photo
 * into the attachment preview sheet — so it leaves the device only through the app's normal encrypted send.
 *
 * Only a safe value ever gets here: a crafted intent yields at most a non-blank text string or a content: Uri the
 * sender typed as an image (image/...). This object performs no I/O — it never opens, reads or copies the Uri, and
 * nothing is saved to the instance-state bundle or disk; the one read of a shared photo is the attachment send's
 * own (encrypted upload, EncryptedFile store). A process death before the send drops the share. Later share routes
 * (e.g. direct share) must hand their content to [offer] too, never reimplement this handoff.
 *
 * Direct share (MSGR-28.2-ANDROID) does: a share started from one of msgr's sharing shortcuts is the same ACTION_SEND
 * plus the shortcut's id, kept as [Share.requestedConversationId] — unvalidated here, since this object does no I/O;
 * the shell re-derives it against msgr.db before choosing that conversation, and shows the picker when it refuses.
 *
 * MSGR-11.205-ANDROID: a photo is accepted only when the intent carries FLAG_GRANT_READ_URI_PERMISSION — the system
 * delivers that grant only after checking that the SENDER may read the Uri — so msgr never reads, with its own
 * permissions (e.g. READ_CONTACTS), a Uri the sending app was not entitled to (confused deputy).
 */
object PendingShare {
    private val ids = AtomicLong()
    private val pending = MutableStateFlow<Share?>(null)

    /** The share waiting for a conversation or for its conversation's composer, or null. */
    val share: StateFlow<Share?> = pending.asStateFlow()

    /**
     * Offers [intent] when it is a share msgr accepts ([ShareIntake]); anything else is ignored. True if offered. A
     * direct-share tap's shortcut id (EXTRA_SHORTCUT_ID) rides along as the requested conversation.
     */
    fun offer(intent: Intent): Boolean {
        val content = if (intent.action == Intent.ACTION_SEND) contentOf(intent) else null
        // Read only once contentOf unparcelled the extras without a failure.
        content?.let { offer(it, intent.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID)) }
        return content != null
    }

    /** The validated content of a share [intent]; null for anything [ShareIntake] refuses or extras that won't read. */
    private fun contentOf(intent: Intent): Content? = try {
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val kind =
            ShareIntake.classify(
                action = intent.action,
                type = intent.type,
                text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
                streamScheme = stream?.scheme,
                streamGranted = (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0,
            )
        when (kind) {
            null -> null
            is ShareIntake.Kind.Text -> Content.Text(kind.text)
            ShareIntake.Kind.Image -> stream?.let(Content::Image)
        }
    } catch (
        // detekt TooGenericExceptionCaught: another app's extras may fail to unparcel (BadParcelableException and
        // kin are RuntimeExceptions); such an intent is refused like any other malformed share, never a crash.
        @Suppress("TooGenericExceptionCaught") e: RuntimeException,
    ) {
        MsgrLogger.error(TAG, "share_intent_unreadable", e)
        null
    }

    private const val TAG = "msgr.share"

    /**
     * Offers already-validated [content]; a newer share replaces one still waiting. [requestedConversationId] is the
     * conversation a direct-share shortcut named, or null for the picker.
     */
    fun offer(
        content: Content,
        requestedConversationId: String? = null,
    ) {
        pending.value = Share(ids.incrementAndGet(), content, conversationId = null, requestedConversationId)
    }

    /** The user picked [conversationId] for [share]; false when a newer share replaced it meanwhile. */
    fun choose(
        share: Share,
        conversationId: String,
    ): Boolean = pending.compareAndSet(share, share.copy(conversationId = conversationId))

    /** The user dismissed the picker for [share]; a newer share is kept. */
    fun consume(share: Share) {
        pending.compareAndSet(share, null)
    }

    /**
     * The content chosen for [conversationId], handed over exactly once (null when nothing is waiting for it), so a
     * second instance of the conversation, or another conversation, never receives it.
     */
    fun take(conversationId: String): Content? {
        var taken: Share? = null
        // Retried only when another share replaced the current one between the read and the swap.
        do {
            val current = pending.value?.takeIf { it.conversationId == conversationId } ?: break
            if (pending.compareAndSet(current, null)) taken = current
        } while (taken == null)
        return taken?.content
    }

    /**
     * One offered share: [id] tells two equal contents apart; [conversationId] is null until the user picked one;
     * [requestedConversationId] is the id a direct-share shortcut named (MSGR-28.2-ANDROID), not yet checked.
     */
    data class Share(
        val id: Long,
        val content: Content,
        val conversationId: String?,
        val requestedConversationId: String? = null,
    )

    /** What was shared: plain text (a URL arrives as text) or one photo's content Uri. */
    sealed interface Content {
        /** Shared text, exactly as the sending app put it. Never printed: [toString] names the kind only. */
        class Text(
            val text: String,
        ) : Content {
            override fun toString(): String = "Text"
        }

        /** A shared photo's content: Uri; read only by the attachment send. Never printed. */
        class Image(
            val uri: Uri,
        ) : Content {
            override fun toString(): String = "Image"
        }
    }
}

/**
 * The validation rule of [PendingShare.offer], pure so it tests on the JVM: ACTION_SEND only (never
 * ACTION_SEND_MULTIPLE or anything else); text/plain with non-blank EXTRA_TEXT of at most [MAX_TEXT_CHARS]; image/...
 * with a content: EXTRA_STREAM the sender granted read access to (MSGR-11.205-ANDROID). Every other shape — a file:
 * or http: stream, an ungranted stream, a missing or wrong type — is refused.
 */
object ShareIntake {
    /** The longest shared text accepted; longer input from another app is refused, not truncated. */
    const val MAX_TEXT_CHARS = 64 * 1024
    internal const val IMAGE_PREFIX = "image/"
    private const val TEXT_PLAIN = "text/plain"

    /** What a valid share carries. */
    sealed interface Kind {
        /** Text, unchanged. */
        class Text(
            val text: String,
        ) : Kind {
            override fun toString(): String = "Text"
        }

        /** One photo by its content Uri. */
        data object Image : Kind
    }

    /**
     * The share [action]/[type] with [text] (EXTRA_TEXT) or a stream of [streamScheme] carries, or null.
     * [streamGranted] says the intent carries the sender's read grant (FLAG_GRANT_READ_URI_PERMISSION); required, never
     * defaulted, so no caller accepts an image without deciding it (MSGR-11.205-ANDROID).
     */
    fun classify(
        action: String?,
        type: String?,
        text: String?,
        streamScheme: String?,
        streamGranted: Boolean,
    ): Kind? {
        if (action != Intent.ACTION_SEND || type == null) return null
        // "text/plain; charset=utf-8" is still plain text: the parameters never decide.
        val mime = type.substringBefore(';').trim().lowercase()
        return when {
            mime == TEXT_PLAIN && !text.isNullOrBlank() && text.length <= MAX_TEXT_CHARS -> Kind.Text(text)
            mime.startsWith(IMAGE_PREFIX) && streamScheme == ContentResolver.SCHEME_CONTENT && streamGranted ->
                Kind.Image
            else -> null
        }
    }
}
