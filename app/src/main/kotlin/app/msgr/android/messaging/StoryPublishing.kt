package app.msgr.android.messaging

import android.content.Context
import android.net.Uri
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.attachments.EncryptedStoryStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.ImageSignature
import app.msgr.android.attachments.UriAttachmentSource
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.messaging.ContentSender
import app.msgr.core.stories.Audience
import app.msgr.core.stories.GroupStorySend
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryDraft
import app.msgr.core.stories.StoryListStore
import app.msgr.core.stories.StoryMediaUpload
import app.msgr.core.stories.StoryProtocolHop
import app.msgr.core.stories.StoryPublication
import app.msgr.core.stories.StoryPublishResult
import app.msgr.core.stories.StoryPublisher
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

/**
 * The app half of the ONE story send path (MSGR-23.8-ANDROID): a thin adapter over :core's [StoryPublisher]. It
 * prepares media (a photo through ImageSanitizer, so no location survives; a video as it is), uploads it once, keeps a
 * private encrypted local copy for the own story row, and saves that row only once the story went out. A post that did
 * not reach everyone is kept, so an identical retry neither uploads again nor re-sends to anyone already reached.
 */
@Suppress("LongParameterList") // One dependency per runtime port; the IO dispatcher is replaceable for verification.
class StoryPublishing internal constructor(
    private val app: Context,
    private val db: MsgrDb,
    private val self: String,
    sender: ContentSender,
    groupSend: GroupStorySend,
    lists: StoryListStore,
    private val enabled: () -> Boolean,
    clock: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val vault = StoryMediaRuntime.store(app)
    private val attachments = EncryptedAttachmentStore(app)
    private val uploader = AttachmentUploader(MsgrHttp, MsgrBlobs(), attachments.outboxDir, MsgrLogger)
    private var pending: Attempt? = null

    private val publisher =
        StoryPublisher(
            self,
            sender,
            { id, story -> enabled() && groupSend.send(id, story) },
            lists,
            clock,
            // Under the protocol lock like every send; a Stories switch turned off meanwhile sends nothing more, and
            // null (not Blocked) keeps that peer unreached, so a later retry still delivers to it.
            StoryProtocolHop { send -> Messaging.protocolWork { if (enabled()) send() else null } },
            MsgrLogger,
        )

    private data class Key(
        val draft: StoryDraft,
        val audience: Audience,
        val input: StoryMediaInput?,
    )

    private class Attempt(val key: Key) {
        lateinit var publication: StoryPublication
        var stage: EncryptedStoryStore.Stage? = null
    }

    /** A media story to My story with no caption: the camera review's story path, and what the first release posted. */
    suspend fun post(input: StoryMediaInput): Boolean = post(input, Audience.MyStory, caption = null, link = null)

    /** A photo or video story to [audience]; true once it reached everyone and its own row is saved. */
    suspend fun post(
        input: StoryMediaInput,
        audience: Audience,
        caption: String?,
        link: String?,
    ): Boolean = run(Key(StoryDraft.Media(caption, link), audience, input))

    /** A text story to [audience]; true once it reached everyone and its own row is saved. */
    suspend fun post(
        draft: StoryDraft.Text,
        audience: Audience,
    ): Boolean = run(Key(draft, audience, null))

    /** Retains each successful delivery on retry. Local media becomes visible only once the post succeeds. */
    private suspend fun run(key: Key): Boolean = mutex.withLock {
        if (!enabled()) return@withLock false
        val attempt = pending?.takeIf { it.key == key } ?: begin(key)
        val conversations = db.conversations.conversations.first()
        val result = withContext(io) { publisher.publish(attempt.publication, conversations) }
        val story = (result as? StoryPublishResult.Posted)?.story ?: return@withLock false
        val row = StoredStory.of(self, story, story.timestamp).copy(viewed = true)
        val saved = withContext(MsgrDb.dispatcher) {
            if (!enabled()) return@withContext false
            attempt.stage?.publish()
            db.stories.insert(row)
            true
        }
        if (!saved) return@withLock false
        withContext(io) { attempt.stage?.close() }
        pending = null
        StoryExpiryRunner.wake()
        true
    }

    private suspend fun begin(key: Key): Attempt {
        withContext(io) { pending?.stage?.close() }
        val attempt = Attempt(key)
        val upload = key.input?.let { input -> StoryMediaUpload { timestamp -> upload(attempt, input, timestamp) } }
        attempt.publication = StoryPublication(key.draft, key.audience, upload)
        pending = attempt
        return attempt
    }

    /** Prepares, uploads once and stages the local copy under the story's own name; null when any step fails. */
    private suspend fun upload(
        attempt: Attempt,
        input: StoryMediaInput,
        timestamp: Long,
    ): AttachmentPointer? = withContext(io) {
        val media = prepareMedia(input.source(app)) ?: return@withContext null
        val uploaded = uploader.upload(media) as? AttachmentUploadResult.Uploaded ?: return@withContext null
        try {
            val face = StoredStory.of(self, Content.Story(timestamp, attachment = uploaded.pointer), timestamp)
            attempt.stage = stageCopy(face, media)
            uploaded.pointer
        } finally {
            attachments.deleteOutboxFile(uploaded.outboxFileName)
        }
    }

    // The bytes decide as well as the label (ImageSignature, MSGR-5.4-ANDROID): a photo whose provider reports no or a
    // wrong MIME type is still re-encoded, never refused as an upload failure or sent with its location.
    private fun prepareMedia(source: AttachmentSource): AttachmentSource? = when {
        source.contentType.startsWith("image/", ignoreCase = true) || source.open().use(ImageSignature::matches) ->
            ImageSanitizer.sanitize(source::open)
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
