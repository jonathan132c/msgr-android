package app.msgr.android.attachments

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.attachments.Mp4Metadata
import app.msgr.core.attachments.StandardVideoSize
import app.msgr.core.attachments.VideoSize
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Strips a captured clip's metadata before it is sent (MSGR-31.19-ANDROID): the clip is re-muxed with [MediaMuxer]
 * writing ONLY its audio and video tracks, so no `udta`, location (`©xyz`, `loci`), XMP or other metadata box is
 * carried over and [MediaMuxer.setLocation] is never called. The rotation is kept as the muxer's orientation hint so
 * the clip still plays upright. MediaMuxer stamps its creation time (now) into the headers, so [Mp4Metadata.zeroTimes]
 * clears it and [Mp4Metadata.requireClean] refuses a result that still carries a location box or a time: a regression
 * fails loudly instead of leaking.
 *
 * Task 8, the standard send size: a clip larger than 1280x720 ([StandardVideoSize]) has its video re-encoded at that
 * size by [VideoScaler] (audio still copied as it is); a clip that already fits is only re-muxed, its samples copied.
 * With HD on ([CaptureQuality.Original], MSGR-31.7-ANDROID) no clip is scaled: every sample is copied at the camera's
 * own size, so the metadata strip below is the only thing that changes.
 *
 * No plaintext INPUT file exists: the extractor reads the encrypted capture through a decrypting stream
 * ([StoryPlaintextCursor]). The ONE plaintext file is the muxer's output, [CaptureStore.sendTemp], which is sealed back
 * into the capture's EncryptedFile and deleted at once, whatever happens (CLAUDE.md, Key Invariants).
 */
internal object VideoRemuxer {
    /** The largest single sample (a key frame) the muxer copy reads; a bigger one fails the send, loudly. */
    private const val SAMPLE_BYTES = 4 * 1024 * 1024
    private const val END_OF_DATA = -1
    private const val VIDEO = "video/"
    private const val AUDIO = "audio/"

    /**
     * Replaces video capture [id] with its metadata-free copy. Throws [IOException] when the clip cannot be read or
     * re-muxed, or when anything identifying survived; the capture is then still the original and the temp is gone.
     */
    fun strip(
        store: CaptureStore,
        id: String,
        quality: CaptureQuality = CaptureQuality.Standard,
    ) {
        val temp = store.sendTemp(id)
        try {
            temp.parentFile?.mkdirs()
            temp.delete()
            val size = store.videoSize(id)
            StoryPlaintextCursor { store.openVideo(id) }.use { cursor ->
                remux(CursorDataSource(cursor, size), temp, quality)
            }
            Mp4Metadata.zeroTimes(temp)
            // MediaMuxer writes its own moov/meta (writer key/values) into every output: blanked to a free box.
            Mp4Metadata.blankMetadata(temp)
            Mp4Metadata.requireClean(temp)
            store.sealVideo(id, temp)
        } finally {
            temp.delete()
        }
    }

    // detekt TooGenericExceptionCaught: MediaExtractor/MediaMuxer/MediaCodec throw IllegalArgumentException,
    // IllegalStateException and RuntimeException for a clip they cannot read; each is "this clip cannot be sent".
    @Suppress("TooGenericExceptionCaught")
    private fun remux(
        source: MediaDataSource,
        temp: File,
        quality: CaptureQuality,
    ) {
        try {
            val tracks = extractorOver(source).useExtractor { readTracks(it) }
            if (tracks.isEmpty()) throw IOException("clip has no audio or video track")
            val video = tracks.firstOrNull { it.video }
            val size = video?.let { quality.videoTarget(it.width, it.height) }
            Output(temp).use { output ->
                if (video == null || size == null) {
                    copyAll(source, tracks, output)
                } else {
                    scaleThenCopyAudio(source, video, tracks.filterNot { it.video }, size, output)
                }
            }
        } catch (e: RuntimeException) {
            throw IOException("clip could not be re-muxed", e)
        }
    }

    /** One audio or video track of the clip, with what the muxer needs to know of it. */
    private class Track(
        val index: Int,
        val format: MediaFormat,
    ) {
        val video = format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith(VIDEO)
        val width get() = format.getInteger(MediaFormat.KEY_WIDTH)
        val height get() = format.getInteger(MediaFormat.KEY_HEIGHT)
        val rotation =
            if (video && format.containsKey(MediaFormat.KEY_ROTATION)) {
                format.getInteger(MediaFormat.KEY_ROTATION)
            } else {
                0
            }
    }

    private fun readTracks(extractor: MediaExtractor): List<Track> {
        val indices = 0 until extractor.trackCount
        return indices.mapNotNull { index ->
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(VIDEO) || mime.startsWith(AUDIO)) Track(index, format) else null
        }
    }

    /**
     * The clip already fits the standard size: every audio and video sample copied as it is, ONE track per extractor
     * pass, as [scaleThenCopyAudio] does. An extractor with several tracks selected returns samples in timestamp order,
     * which hops back and forth between a muxed MP4's interleaved chunks; every backward read through the decrypting
     * cursor re-decrypts the capture from byte 0, while a single track's samples only move forward.
     */
    private fun copyAll(
        source: MediaDataSource,
        tracks: List<Track>,
        output: Output,
    ) {
        val mapped = tracks.associate { track -> track.index to output.muxer.addTrack(track.format) }
        output.start(tracks.firstOrNull { it.video }?.rotation ?: 0)
        mapped.forEach { (index, muxerTrack) ->
            extractorOver(source).useExtractor { extractor ->
                extractor.selectTrack(index)
                copySamples(extractor, output.muxer, mapOf(index to muxerTrack))
            }
        }
    }

    /**
     * Task 8: the video track re-encoded at [size] by [VideoScaler] (the muxer starts once the encoder names its
     * format), then every audio sample copied as it is from a second pass over the same decrypting source.
     */
    private fun scaleThenCopyAudio(
        source: MediaDataSource,
        video: Track,
        audio: List<Track>,
        size: VideoSize,
        output: Output,
    ) {
        val audioTracks = audio.associate { track -> track.index to output.muxer.addTrack(track.format) }
        extractorOver(source).useExtractor { extractor ->
            extractor.selectTrack(video.index)
            VideoScaler.scale(extractor, extractor.getTrackFormat(video.index), size, output.videoSink(video.rotation))
        }
        if (!output.started) throw IOException("the encoder produced no video")
        if (audioTracks.isEmpty()) return
        extractorOver(source).useExtractor { extractor ->
            audioTracks.keys.forEach(extractor::selectTrack)
            copySamples(extractor, output.muxer, audioTracks)
        }
    }

    private fun extractorOver(source: MediaDataSource): MediaExtractor = MediaExtractor().apply {
        try {
            setDataSource(source)
        } catch (e: IOException) {
            release()
            throw e
        }
    }

    private inline fun <T> MediaExtractor.useExtractor(block: (MediaExtractor) -> T): T = try {
        block(this)
    } finally {
        release()
    }

    /** The muxer over the send temp: started once, with the clip's rotation as its orientation hint. */
    private class Output(
        temp: File,
    ) : AutoCloseable {
        val muxer = MediaMuxer(temp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
            private set

        fun start(rotation: Int) {
            muxer.setOrientationHint(rotation)
            muxer.start()
            started = true
        }

        fun videoSink(rotation: Int): ScaledVideoSink = object : ScaledVideoSink {
            private var track = -1

            override fun started(format: MediaFormat) {
                check(track < 0) { "the encoder changed its format twice" }
                track = muxer.addTrack(format)
                start(rotation)
            }

            override fun sample(
                buffer: ByteBuffer,
                info: MediaCodec.BufferInfo,
            ) {
                check(track >= 0) { "an encoded sample before the encoder's format" }
                muxer.writeSampleData(track, buffer, info)
            }
        }

        override fun close() {
            try {
                if (started) muxer.stop()
            } finally {
                muxer.release()
            }
        }
    }

    private fun copySamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        tracks: Map<Int, Int>,
    ) {
        val buffer = ByteBuffer.allocate(SAMPLE_BYTES)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) return
            val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
            info.set(0, size, extractor.sampleTime, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            val track = checkNotNull(tracks[extractor.sampleTrackIndex]) { "sample of an unselected track" }
            muxer.writeSampleData(track, buffer, info)
            extractor.advance()
        }
    }

    /** The extractor's random-access view of the decrypting stream: a forward read costs one pass, a seek back one. */
    private class CursorDataSource(
        private val cursor: StoryPlaintextCursor,
        private val size: Long,
    ) : MediaDataSource() {
        override fun getSize(): Long = size

        override fun readAt(
            position: Long,
            buffer: ByteArray,
            offset: Int,
            size: Int,
        ): Int {
            if (position >= this.size) return END_OF_DATA
            val stream = cursor.take(position)
            val count =
                try {
                    stream.read(buffer, offset, minOf(size.toLong(), this.size - position).toInt())
                } catch (e: IOException) {
                    stream.close()
                    throw e
                }
            if (count > 0) cursor.park(stream, position + count) else stream.close()
            return if (count > 0) count else END_OF_DATA
        }

        // The cursor is closed by its owner (strip), after the extractor is released.
        override fun close() = Unit
    }
}
