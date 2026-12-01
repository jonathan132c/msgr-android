package app.msgr.android.share

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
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
 */
object PendingShare {
    private val ids = AtomicLong()
    private val pending = MutableStateFlow<Share?>(null)

    /** The share waiting for a conversation or for its conversation's composer, or null. */
    val share: StateFlow<Share?> = pending.asStateFlow()

    /** Offers [intent] when it is a share msgr accepts ([ShareIntake]); anything else is ignored. True if offered. */
    fun offer(intent: Intent): Boolean {
        val content = if (intent.action == Intent.ACTION_SEND) contentOf(intent) else null
        content?.let(::offer)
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

    /** Offers already-validated [content]; a newer share replaces one still waiting. */
    fun offer(content: Content) {
        pending.value = Share(ids.incrementAndGet(), content, conversationId = null)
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

    /** One offered share: [id] tells two equal contents apart; [conversationId] is null until the user picked one. */
    data class Share(
        val id: Long,
        val content: Content,
        val conversationId: String?,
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
 * with a content: EXTRA_STREAM. Every other shape — a file: or http: stream, a missing or wrong type — is refused.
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

    /** The share [action]/[type] with [text] (EXTRA_TEXT) or a stream of [streamScheme] carries, or null. */
    fun classify(
        action: String?,
        type: String?,
        text: String?,
        streamScheme: String?,
    ): Kind? {
        if (action != Intent.ACTION_SEND || type == null) return null
        // "text/plain; charset=utf-8" is still plain text: the parameters never decide.
        val mime = type.substringBefore(';').trim().lowercase()
        return when {
            mime == TEXT_PLAIN && !text.isNullOrBlank() && text.length <= MAX_TEXT_CHARS -> Kind.Text(text)
            mime.startsWith(IMAGE_PREFIX) && streamScheme == ContentResolver.SCHEME_CONTENT -> Kind.Image
            else -> null
        }
    }
}
