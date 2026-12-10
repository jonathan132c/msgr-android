package app.msgr.android.ui.conversation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.msgr.android.R
import app.msgr.android.attachments.AttachmentBitmaps
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.attachments.GifPlayback
import app.msgr.android.attachments.VoicePlayer
import app.msgr.android.attachments.VoiceRecorder
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.AttachmentSendOutcome
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.notify.MessageSounds
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.MessageRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * The conversation's attachment state and events (MSGR-5.4-ANDROID), kept out of ConversationRoute: the attachment
 * menu, the picked photo's preview sheet, hold-to-record (RECORD_AUDIO asked for at the first hold), voice playback
 * with its speed, and the view-once viewer. Sends and the view-once deletion run on the messaging runtime's own scope
 * ([app.msgr.android.messaging.AttachmentRuntime]), so leaving the screen never cancels them. Main thread only.
 */
// detekt TooManyFunctions: it implements the attachment half of ConversationActions, one function per control.
// InjectDispatcher: decrypting and decoding a photo or a voice note is file and CPU work that belongs on IO.
@Suppress("TooManyFunctions", "InjectDispatcher")
internal class AttachmentController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val runtime: () -> MessagingRuntime?,
    private val conversation: () -> ConversationRow?,
) {
    var menuOpen by mutableStateOf(false)
        private set
    var picked by mutableStateOf<PickedPhoto?>(null)
        private set
    var sendingPhoto by mutableStateOf<PickedPhoto?>(null)
        private set
    var showsSendingPhoto by mutableStateOf(false)
        private set
    private var previewJob: Job? = null
    var recording by mutableStateOf(false)
        private set
    var voice by mutableStateOf(VoicePlayback())
        private set
    var viewOnceOpen by mutableStateOf<String?>(null)
        private set

    private val recorder = VoiceRecorder(context)
    private val player = VoicePlayer()

    /** Set by [rememberAttachmentController] to the activity-result launchers. */
    var launchMediaPicker: () -> Unit = {}
    var launchVideoPicker: () -> Unit = {}
    var launchFilePicker: () -> Unit = {}
    var requestMicrophone: () -> Unit = {}

    /**
     * Decoded photos of this screen, so a bubble scrolled back into view is not decrypted and decoded again
     * (MSGR-11.22-ANDROID). Memory only, dropped with the screen, bounded in bytes. The open view-once photo is never
     * put in it: its plaintext must not outlive the viewer.
     */
    private val decoded =
        DecodedPhotos(
            object : LruCache<String, ImageBitmap>(cacheBytes()) {
                override fun sizeOf(
                    key: String,
                    value: ImageBitmap,
                ): Int = value.asAndroidBitmap().allocationByteCount
            },
        )

    /** The zoomable image viewer of a normal photo (MSGR-5.8-ANDROID); it shares the decoded-photo cache. */
    val viewer = ImageViewerState(scope, runtime, decoded)

    /** Stored photos for the screen, decrypted from the EncryptedFile into memory only. */
    val images =
        AttachmentImages { messageId, index ->
            val viewOnce = messageId == viewOnceOpen
            val key = ImageViewerState.key(messageId, index)
            if (!viewOnce) decoded.get(key)?.let { return@AttachmentImages it }
            // MSGR-5.8-ANDROID: a thumbnail composed before the runtime is up waits for it, rather than reading as a
            // photo that cannot be shown ("Image unavailable") for good.
            val store = snapshotFlow { runtime() }.filterNotNull().first().attachments.store
            withContext(Dispatchers.IO) {
                try {
                    if (!store.exists(messageId, index)) return@withContext null
                    AttachmentBitmaps.decode(DISPLAY_EDGE) { store.openPlaintext(messageId, index) }
                        ?.asImageBitmap()
                        // MSGR-11.43-ANDROID: refused once the viewer has forgotten this photo (its message is gone).
                        ?.also { if (!viewOnce) decoded.put(key, it) }
                } catch (e: IOException) {
                    MsgrLogger.error(TAG, "attachment_display_failed", e)
                    null
                } catch (e: GeneralSecurityException) {
                    MsgrLogger.error(TAG, "attachment_display_failed", e)
                    null
                }
            }
        }

    /** The screen's GIF loads (MSGR-11.68-ANDROID: at most [GifLoads.MAX_CONCURRENT] read and decode at once). */
    private val gifLoads = GifLoads()

    /**
     * Stored GIFs for the screen (MSGR-5.14-ANDROID): decrypted from the EncryptedFile into memory (at most
     * [AttachmentPointer.MAX_GIF_BYTES]) and decoded on IO, a bounded number at a time ([gifLoads]); never put in the
     * decoded-photo cache, and dropped with their bubble. Bytes that are missing, unreadable or not a decodable GIF
     * load as [GifLoad.Fallback].
     */
    val gifs =
        AttachmentGifs { messageId, index ->
            val store = snapshotFlow { runtime() }.filterNotNull().first().attachments.store
            gifLoads.load(
                read = { readGif(store, messageId, index) },
                decode = { GifPlayback.decode(context.resources, it, DISPLAY_EDGE) },
            )
        }

    fun toggleMenu() {
        menuOpen = !menuOpen
    }

    fun pickMedia() {
        menuOpen = false
        launchMediaPicker()
    }

    fun pickFile() {
        menuOpen = false
        launchFilePicker()
    }

    fun pickVideo() {
        menuOpen = false
        launchVideoPicker()
    }

    fun onPickedMedia(uri: Uri?) {
        if (uri != null) preview(uri)
    }

    fun onPickedVideo(uri: Uri?) {
        if (uri != null) send(listOf(uri), viewOnce = false, pickedVideo = true)
    }

    /**
     * A photo shared from another app (MSGR-28.3-ANDROID) opens in the preview sheet exactly like a picked one, and
     * is read only by that preview's in-memory decode and the encrypted send. Unlike the photo picker's result, the
     * provider's own type must be image/...: anything else (a video, a file, a type the provider will not tell) is
     * never sent without the sheet, and says it could not be attached. The provider can be any app, cold or slow, so
     * its type is asked for once, on IO, never on the main thread.
     */
    fun onSharedImage(uri: Uri) {
        scope.launch {
            val type =
                withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.getType(uri)
                    } catch (e: SecurityException) {
                        MsgrLogger.error(TAG, "shared_image_type_refused", e)
                        null
                    }
                }
            if (isSharedImage(type)) {
                preview(uri)
            } else {
                Toast.makeText(context, R.string.conversation_attachment_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Opens the preview sheet on photo [uri] and decodes its preview in memory, off the main thread. */
    private fun preview(uri: Uri) {
        previewJob?.cancel()
        picked = PickedPhoto(uri, preparing = true)
        previewJob = scope.launch {
            val preview = decodePicked(uri)
            picked = picked?.copy(preview = preview, preparing = false)
        }
    }

    /** The document picker returned [uri]: sent at once. */
    fun onPickedFile(uri: Uri?) {
        if (uri != null) send(listOf(uri), viewOnce = false)
    }

    fun toggleViewOnce(viewOnce: Boolean) {
        picked = picked?.copy(viewOnce = viewOnce)
    }

    fun sendPicked() {
        val photo = picked?.takeUnless { it.preparing } ?: return
        if (sendingPhoto != null) return
        val started = send(listOf(photo.uri), photo.viewOnce) {
            showsSendingPhoto = false
            sendingPhoto = null
        }
        if (started) {
            sendingPhoto = photo
            showsSendingPhoto = true
            picked = null
        }
    }

    fun cancelPicked() {
        previewJob?.cancel()
        picked = null
        showsSendingPhoto = false
    }

    fun voiceStart() {
        val permission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
        if (permission != PackageManager.PERMISSION_GRANTED) {
            requestMicrophone()
            return
        }
        player.release()
        voice = voice.copy(messageId = null, playing = false)
        recording = recorder.start()
    }

    fun voiceRelease() {
        val recorded = if (recording) recorder.stop() else null
        recording = false
        val row = conversation()
        val ready = runtime()
        when {
            recorded == null -> Unit
            row == null || ready == null -> recorded.file.delete()
            else -> ready.attachments.launchSend({ sendVoice(row, recorded.file, recorded.durationMs) }, ::report)
        }
    }

    fun voiceCancel() {
        recording = false
        recorder.cancel()
    }

    /** RECORD_AUDIO was answered; a refusal says why the mic does nothing. */
    fun onMicrophoneAnswer(granted: Boolean) {
        if (!granted) Toast.makeText(context, R.string.conversation_mic_denied, Toast.LENGTH_SHORT).show()
    }

    fun togglePlay(message: MessageRow) {
        val loaded = voice.messageId == message.id && player.current == message.id
        when {
            loaded && voice.playing -> {
                player.pause()
                voice = voice.copy(playing = false)
            }
            loaded -> {
                player.resume()
                voice = voice.copy(playing = true)
            }
            else -> play(message.id)
        }
    }

    fun cycleSpeed() {
        val next = voice.speed.next()
        player.setSpeed(next.factor)
        voice = voice.copy(speed = next)
    }

    fun openViewOnce(message: MessageRow) {
        viewOnceOpen = message.id
    }

    fun closeViewOnce() {
        val id = viewOnceOpen ?: return
        viewOnceOpen = null
        // Never cached while open; dropped anyway, so no later change to that rule can keep a viewed photo around.
        decoded.remove("$id/0")
        runtime()?.attachments?.closeViewOnce(id)
    }

    /**
     * The screen left: an open view-once photo is consumed (a rotation or any teardown must not let it be reopened),
     * the image viewer closes and the decoded photos are dropped (MSGR-5.8-ANDROID: an app lock disposes the screen, so
     * this is also what clears the viewer then), the microphone closes and the player stops.
     */
    fun release() {
        closeViewOnce()
        viewer.close()
        decoded.evictAll()
        recorder.cancel()
        player.release()
    }

    private fun play(messageId: String) {
        val store = runtime()?.attachments?.store ?: return
        scope.launch {
            val audio =
                withContext(Dispatchers.IO) {
                    try {
                        store.readPlaintext(messageId, 0, AttachmentPointer.MAX_VOICE_BYTES)
                    } catch (e: IOException) {
                        MsgrLogger.error(TAG, "voice_read_failed", e)
                        null
                    } catch (e: GeneralSecurityException) {
                        MsgrLogger.error(TAG, "voice_read_failed", e)
                        null
                    } catch (e: OutOfMemoryError) {
                        // Bounded above, so this is a heap already near its limit: skip playback, never crash.
                        MsgrLogger.error(TAG, "voice_read_failed", e)
                        null
                    }
                } ?: return@launch
            player.play(messageId, audio, voice.speed.factor) { voice = voice.copy(messageId = null, playing = false) }
            voice = voice.copy(messageId = messageId, playing = player.isPlaying)
        }
    }

    private fun send(
        uris: List<Uri>,
        viewOnce: Boolean,
        pickedVideo: Boolean = false,
        onDone: () -> Unit = {},
    ): Boolean {
        val row = conversation()
        val ready = runtime()
        if (row == null || ready == null) return false
        ready.attachments.launchSend({ sendPicked(row, uris, viewOnce, pickedVideo) }) { outcome ->
            // MSGR-20.1-ANDROID: the outgoing tone once the picked attachment reached the outbox, never on a refusal.
            // A voice note (voiceRelease) is not onSendPicked's send and stays silent.
            MessageSounds.get(context).sentAttachment(outcome)
            report(outcome)
            onDone()
        }
        return true
    }

    private fun report(outcome: AttachmentSendOutcome) {
        val message =
            when (outcome) {
                AttachmentSendOutcome.Queued -> return
                AttachmentSendOutcome.TooLarge -> R.string.conversation_attachment_too_large
                AttachmentSendOutcome.Failed -> R.string.conversation_attachment_send_failed
            }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    /** A stored GIF's decrypted bytes (blocking; run on IO by [GifLoads]), null when missing or unreadable. */
    private fun readGif(
        store: EncryptedAttachmentStore,
        messageId: String,
        index: Int,
    ): ByteArray? = try {
        if (store.exists(messageId, index)) {
            store.readPlaintext(messageId, index, AttachmentPointer.MAX_GIF_BYTES)
        } else {
            null
        }
    } catch (e: IOException) {
        MsgrLogger.error(TAG, "gif_read_failed", e)
        null
    } catch (e: GeneralSecurityException) {
        MsgrLogger.error(TAG, "gif_read_failed", e)
        null
    } catch (e: OutOfMemoryError) {
        MsgrLogger.error(TAG, "gif_read_failed", e)
        null
    }

    private suspend fun decodePicked(uri: Uri): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            AttachmentBitmaps.decode(DISPLAY_EDGE) {
                context.contentResolver.openInputStream(uri) ?: throw IOException("no stream for the picked photo")
            }?.asImageBitmap()
        } catch (e: IOException) {
            MsgrLogger.error(TAG, "picked_preview_failed", e)
            null
        } catch (e: SecurityException) {
            MsgrLogger.error(TAG, "picked_preview_failed", e)
            null
        }
    }

    private companion object {
        const val TAG = "msgr.conversation"

        /** Photos are decoded for the screen at most this many pixels on the long edge (the image viewer's too). */
        const val DISPLAY_EDGE = ImageViewerState.DISPLAY_EDGE

        /** The decoded-photo cache takes at most this fraction of the heap: 1/8, Android's usual bitmap-cache share. */
        const val CACHE_HEAP_DIVISOR = 8

        /** The decoded-photo cache's size in bytes. */
        fun cacheBytes(): Int {
            val bytes = Runtime.getRuntime().maxMemory() / CACHE_HEAP_DIVISOR
            return bytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
    }
}

/** The [AttachmentController] of one conversation screen, with its pickers and microphone request wired. */
@Composable
internal fun rememberAttachmentController(
    runtime: () -> MessagingRuntime?,
    conversation: () -> ConversationRow?,
): AttachmentController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(context) { AttachmentController(context, scope, runtime, conversation) }
    val media =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { controller.onPickedMedia(it) }
    val video =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { controller.onPickedVideo(it) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { controller.onPickedFile(it) }
    val mic =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            controller.onMicrophoneAnswer(it)
        }
    controller.launchMediaPicker = {
        media.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    controller.launchVideoPicker = {
        video.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }
    controller.launchFilePicker = { file.launch(arrayOf(ANY_TYPE)) }
    controller.requestMicrophone = { mic.launch(Manifest.permission.RECORD_AUDIO) }
    DisposableEffect(controller) { onDispose { controller.release() } }
    return controller
}

private const val ANY_TYPE = "*/*"

/**
 * Whether a shared Uri's provider [type] is a photo the preview sheet takes (MSGR-28.3-ANDROID): image/... in any
 * case.
 */
internal fun isSharedImage(type: String?): Boolean = type.orEmpty().lowercase().startsWith("image/")
