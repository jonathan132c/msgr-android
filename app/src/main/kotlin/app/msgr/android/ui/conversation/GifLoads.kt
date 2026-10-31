package app.msgr.android.ui.conversation

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * The GIF loads of one conversation screen (MSGR-5.14-ANDROID), apart from AttachmentController so the read/decode
 * step tests on the JVM: each reads the whole decrypted GIF into memory (at most
 * [app.msgr.core.content.AttachmentPointer.MAX_GIF_BYTES]) and decodes it on [io]. MSGR-11.68-ANDROID: at most
 * [MAX_CONCURRENT] run at once — every composed GifBubble starts one, so a screen of GIFs would otherwise buffer that
 * many whole files at the same time; the rest wait for a slot (a cancelled bubble leaves the queue).
 */
internal class GifLoads(
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val slots = Semaphore(MAX_CONCURRENT)

    /** [read]s the bytes and [decode]s them on [io] once a slot is free ([GifDecoding.load]: what falls back). */
    suspend fun <T : Any> load(
        read: suspend () -> ByteArray?,
        decode: (ByteArray) -> T?,
    ): GifLoad<T> = slots.withPermit { withContext(io) { GifDecoding.load(read(), decode) } }

    /** The bound. */
    companion object {
        /** How many GIFs one screen reads and decodes at once (2 x 16 MiB at most in flight). */
        const val MAX_CONCURRENT = 2
    }
}
