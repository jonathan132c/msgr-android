package app.msgr.android.messaging

import android.content.Context
import android.net.Uri
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.attachments.EncryptedStoryStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.UriAttachmentSource
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.content.Content
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.SendResult
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.InputStream

sealed interface StoryMediaInput {
    data class Library(val uri: Uri) : StoryMediaInput
    data class Capture(val id: String) : StoryMediaInput
}

/** Prepares a private local copy while publishing encrypted media to the accepted My story audience. */
@Suppress("LongParameterList") // One dependency per runtime port; the IO dispatcher is replaceable for verification.
class StoryPublishing internal constructor(
    private val app: Context,
    private val db: MsgrDb,
    private val self: String,
    private val sender: ContentSender,
    private val enabled: () -> Boolean,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val vault = StoryMediaRuntime.store(app)
    private val attachments = EncryptedAttachmentStore(app)
    private val uploader = AttachmentUploader(MsgrHttp, MsgrBlobs(), attachments.outboxDir, MsgrLogger)
    private var pending: Publication? = null
    private var lastTimestamp = 0L

    private data class Publication(
        val input: StoryMediaInput,
        val content: Content.Story,
        val row: StoredStory,
        val stage: EncryptedStoryStore.Stage,
        val reached: MutableSet<String> = mutableSetOf(),
    )

    /** Retains each successful delivery on retry. Local media becomes visible only once the post succeeds. */
    suspend fun post(input: StoryMediaInput): Boolean = mutex.withLock {
        if (!enabled()) return@withLock false
        val attempt = pending?.takeIf { it.input == input } ?: withContext(io) {
            pending?.stage?.close()
            prepare(input).also { pending = it }
        } ?: return@withLock false
        if (!deliver(attempt)) return@withLock false
        val saved = withContext(MsgrDb.dispatcher) {
            if (!enabled()) return@withContext false
            attempt.stage.publish()
            db.stories.insert(attempt.row)
            true
        }
        if (!saved) return@withLock false
        withContext(io) { attempt.stage.close() }
        pending = null
        StoryExpiryRunner.wake()
        true
    }

    private suspend fun deliver(attempt: Publication): Boolean {
        val audience = db.conversations.conversations.first().mapNotNull { row ->
            row.peerAci?.takeIf { row.kind == ConversationKind.Direct && !row.request && !row.blocked && it != self }
        }.distinct()
        for (peer in audience) {
            if (peer in attempt.reached) continue
            val sent = Messaging.protocolWork {
                if (enabled()) sender.send(peer, attempt.content, attempt.content.timestamp) else SendResult.Blocked
            }
            if (sent == SendResult.Sent) attempt.reached.add(peer)
        }
        return audience.all { it in attempt.reached } && enabled()
    }

    @Suppress("ReturnCount") // Failed preparation and upload leave no staged publication.
    private fun prepare(input: StoryMediaInput): Publication? {
        val media = prepareMedia(input.source(app)) ?: return null
        val uploaded = uploader.upload(media) as? AttachmentUploadResult.Uploaded ?: return null
        return try {
            val timestamp = maxOf(clock(), lastTimestamp + 1)
            lastTimestamp = timestamp
            val content = Content.Story(timestamp = timestamp, attachment = uploaded.pointer)
            val row = StoredStory.of(self, content, timestamp).copy(viewed = true)
            Publication(input, content, row, stageCopy(row, media))
        } finally {
            attachments.deleteOutboxFile(uploaded.outboxFileName)
        }
    }

    private fun prepareMedia(source: AttachmentSource): AttachmentSource? = when {
        source.contentType.startsWith("image/", ignoreCase = true) -> ImageSanitizer.sanitize(source::open)
        source.contentType.startsWith("video/", ignoreCase = true) -> source
        else -> null
    }

    private fun stageCopy(row: StoredStory, media: AttachmentSource): EncryptedStoryStore.Stage {
        val stage = StoryMediaRuntime.stage(vault, row)
        var staged = false
        try {
            media.open().use { sourceStream -> stage.open().use { sourceStream.copyTo(it) } }
            staged = true
            return stage
        } finally {
            if (!staged) stage.close()
        }
    }
}

internal fun StoryMediaInput.source(app: Context): AttachmentSource = when (this) {
    is StoryMediaInput.Library -> UriAttachmentSource(app, uri)
    is StoryMediaInput.Capture -> {
        val capture = CaptureStore(app)
        val video = capture.isVideo(id)
        object : AttachmentSource {
            override val size = -1L
            override val contentType = if (video) "video/mp4" else "image/jpeg"
            override val fileName = if (video) "story.mp4" else "story.jpg"
            override fun open(): InputStream {
                if (video) return capture.openVideo(id)
                return ByteArrayInputStream(capture.read(id))
            }
        }
    }
}
