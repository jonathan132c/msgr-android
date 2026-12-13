package app.msgr.android.attachments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.core.graphics.createBitmap
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import app.msgr.android.BuildConfig
import app.msgr.android.log.MsgrLogger
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.PhotoEdits
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Burns a capture's text items into its video frames (MSGR-31.23-ANDROID) with Media3 Transformer: the ONE place a
 * clip's edit list becomes pixels, as [CaptureEditFlattener] is for a photo. The text is drawn by
 * [PhotoEditPainter.paintTexts], the very code the photo uses, onto a transparent bitmap the size of the (upright)
 * video frame, which an [OverlayEffect] lays over every frame. A text-only list is the identity [FlattenPlan], so the
 * overlay needs no crop or turn handling.
 *
 * No plaintext INPUT file exists: the export reads the encrypted capture through [StoryVideoDataSource], the same
 * decrypting source the review's player uses. The ONE plaintext file is the export's output, [CaptureStore.sendTemp]
 * (<id>.send.mp4, the slot [VideoRemuxer] already uses; CLAUDE.md's Key Invariants), sealed back into the capture's
 * EncryptedFile by [CaptureStore.sealVideo] and deleted at once, whatever happens. The metadata strip then runs over
 * the burned clip. Logs are event names only.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal object VideoTextBurner {
    /** A clip is at most 60 s; a software encoder is slow, so the budget is generous, but it IS bounded. */
    const val BURN_TIMEOUT_MS = 10 * 60 * 1000L

    /** How long a cancelled export gets to let go of its output file before the temp is deleted anyway. */
    private const val CANCEL_WAIT_MS = 5_000L
    private const val LOG_TAG = "msgr.camera"

    /**
     * Replaces video capture [id] with itself carrying [edits]' text, drawn in [face]. Throws [IOException] when the
     * clip cannot be exported (event `capture_burn_failed`), when it takes longer than [BURN_TIMEOUT_MS]
     * (`capture_burn_timeout`) or does not fit in memory; the capture is then still the original and the temp is gone.
     */
    fun burn(
        context: Context,
        store: CaptureStore,
        id: String,
        edits: PhotoEdits,
        face: Typeface,
    ) {
        require(edits.isTextOnly) { "only text can be burned into a video" }
        val temp = store.sendTemp(id)
        val thread = HandlerThread("msgr-burn").apply { start() }
        try {
            temp.parentFile?.mkdirs()
            temp.delete()
            val size = store.videoSize(id)
            StoryPlaintextCursor { store.openVideo(id) }.use { cursor ->
                export(context, Source(cursor, size), TextOverlay(edits, face), temp, thread.looper)
            }
            store.sealVideo(id, temp)
        } catch (e: OutOfMemoryError) {
            MsgrLogger.error(LOG_TAG, "capture_burn_failed", e)
            throw IOException("video too large to edit", e)
        } finally {
            temp.delete()
            thread.quitSafely()
        }
    }

    private class Source(
        val cursor: StoryPlaintextCursor,
        val length: Long,
    )

    /** One run of Transformer on [looper], waited on for at most [BURN_TIMEOUT_MS]. */
    // detekt TooGenericExceptionCaught: Transformer's builders throw IllegalStateException and
    // IllegalArgumentException for a clip or an effect they cannot take; each is "this clip cannot be sent".
    @Suppress("TooGenericExceptionCaught")
    private fun export(
        context: Context,
        source: Source,
        overlay: TextOverlay,
        temp: java.io.File,
        looper: Looper,
    ) {
        val finished = CountDownLatch(1)
        val problem = AtomicReference<Throwable?>()
        val running = AtomicReference<Transformer?>()
        val listener =
            object : Transformer.Listener {
                override fun onCompleted(
                    composition: Composition,
                    exportResult: ExportResult,
                ) {
                    VideoTextBurnProbe.report(exportResult)
                    finished.countDown()
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    problem.set(exportException)
                    finished.countDown()
                }
            }
        val handler = Handler(looper)
        handler.post {
            try {
                val transformer = transformer(context, source, looper, listener)
                running.set(transformer)
                transformer.start(editedItem(overlay), temp.absolutePath)
            } catch (e: RuntimeException) {
                problem.set(e)
                finished.countDown()
            }
        }
        if (!finished.await(BURN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            cancel(handler, running)
            MsgrLogger.error(LOG_TAG, "capture_burn_timeout", IOException("burn timed out"))
            throw IOException("video burn timed out")
        }
        problem.get()?.let { error ->
            MsgrLogger.error(LOG_TAG, "capture_burn_failed", error)
            throw IOException("video burn failed", error)
        }
    }

    /** [Transformer.cancel] runs on the looper that owns it; waited on briefly so the output file is let go of. */
    private fun cancel(
        handler: Handler,
        running: AtomicReference<Transformer?>,
    ) {
        val cancelled = CountDownLatch(1)
        handler.post {
            try {
                running.get()?.cancel()
            } finally {
                cancelled.countDown()
            }
        }
        cancelled.await(CANCEL_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    private fun transformer(
        context: Context,
        source: Source,
        looper: Looper,
        listener: Transformer.Listener,
    ): Transformer {
        val factory =
            ProgressiveMediaSource.Factory { StoryVideoDataSource(source.cursor, source.length) }
        val decoders = DefaultDecoderFactory.Builder(context).build()
        val bitmaps = DataSourceBitmapLoader(context)
        val loader = DefaultAssetLoaderFactory(context, decoders, Clock.DEFAULT, factory, bitmaps)
        return Transformer
            .Builder(context)
            .setLooper(looper)
            .setAssetLoaderFactory(loader)
            .addListener(listener)
            .build()
    }

    private fun editedItem(overlay: TextOverlay): EditedMediaItem {
        val item = MediaItem.Builder().setUri(StoryVideoDataSource.URI).setMimeType("video/mp4").build()
        val video: List<Effect> = listOf(OverlayEffect(listOf<TextureOverlay>(overlay)))
        return EditedMediaItem.Builder(item).setEffects(Effects(emptyList(), video)).build()
    }

    /**
     * The overlay: one transparent bitmap the size of the frame the effect is given, the text drawn on it once. The
     * size is the frame's own (after any rotation Transformer applied), so the text lands upright wherever the clip's
     * rotation hint pointed.
     */
    private class TextOverlay(
        private val edits: PhotoEdits,
        private val face: Typeface,
    ) : BitmapOverlay() {
        private var bitmap: Bitmap? = null

        override fun configure(videoSize: Size) {
            super.configure(videoSize)
            bitmap?.recycle()
            val flat = createBitmap(videoSize.width, videoSize.height)
            val plan = FlattenPlan.of(videoSize.width, videoSize.height, edits)
            val shortEdge = minOf(videoSize.width, videoSize.height).toFloat()
            PhotoEditPainter.paintTexts(Canvas(flat), plan, edits, shortEdge, face)
            bitmap = flat
        }

        override fun getBitmap(presentationTimeUs: Long): Bitmap = checkNotNull(bitmap) { "overlay not configured" }

        override fun release() {
            super.release()
            bitmap?.recycle()
            bitmap = null
        }
    }
}

/** What one Transformer export came out as, for the instrumented proof that Transformer made the clip. */
internal class BurnExport(
    val videoEncoderName: String?,
    val width: Int,
    val height: Int,
    val succeeded: Boolean,
)

/**
 * Test-only observation of the burn-in: [onExport] is null in production and a release build never calls it even if
 * set (the CameraSendVideoProbe pattern). It reports each finished Transformer export; no control is exposed.
 */
internal object VideoTextBurnProbe {
    var onExport: ((BurnExport) -> Unit)? = null

    @androidx.annotation.OptIn(UnstableApi::class)
    fun report(result: ExportResult) {
        if (BuildConfig.DEBUG) {
            onExport?.invoke(
                BurnExport(result.videoEncoderName, result.width, result.height, result.exportException == null),
            )
        }
    }
}
