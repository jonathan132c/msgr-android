package app.msgr.android.attachments

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import app.msgr.core.attachments.VideoSize
import java.io.IOException
import java.nio.ByteBuffer

/** Where [VideoScaler] puts what it encodes: the output format once known, then each encoded sample in order. */
internal interface ScaledVideoSink {
    fun started(format: MediaFormat)

    fun sample(
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
    )
}

/**
 * Scales a clip's video track down to the standard send size (MSGR-31.19-ANDROID task 8,
 * [app.msgr.core.attachments.StandardVideoSize]): decoder → a GPU texture ([DecoderOutputSurface]) → one scaling
 * draw → the H.264 encoder's input surface ([EncoderInputSurface]). Frames stay in codec and GPU memory: no plaintext
 * file is written here — the encoded samples go straight to [ScaledVideoSink], i.e. the same muxer output
 * [VideoRemuxer] already writes. Every wait is bounded; a codec that stops making progress fails the send with an
 * [IOException].
 */
internal object VideoScaler {
    private const val MIME_AVC = "video/avc"
    private const val BIT_RATE = 4_000_000
    private const val FRAME_RATE = 30
    private const val KEY_FRAME_SECONDS = 1

    /**
     * Encodes [extractor]'s selected video track (format [input], read from the start) at [size] into [sink]. The
     * rotation hint is NOT applied to the pixels: the caller keeps it as the muxer's orientation hint.
     */
    fun scale(
        extractor: MediaExtractor,
        input: MediaFormat,
        size: VideoSize,
        sink: ScaledVideoSink,
    ) {
        // A decoder rendering to a surface would apply the rotation itself; the muxer hint carries it instead.
        input.setInteger(MediaFormat.KEY_ROTATION, 0)
        val encoder = MediaCodec.createEncoderByType(MIME_AVC)
        try {
            encoder.configure(outputFormat(size), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            EncoderInputSurface(encoder.createInputSurface()).use { target ->
                encoder.start()
                DecoderOutputSurface(size.width, size.height).use { frames ->
                    decode(input, frames) { decoder ->
                        ScaleLoop(extractor, decoder, encoder, frames, target, sink).run()
                    }
                }
            }
        } finally {
            encoder.release()
        }
    }

    /** Runs [block] with a started decoder for [input] rendering into [frames]; released whatever happens. */
    private inline fun decode(
        input: MediaFormat,
        frames: DecoderOutputSurface,
        block: (MediaCodec) -> Unit,
    ) {
        val decoder = MediaCodec.createDecoderByType(checkNotNull(input.getString(MediaFormat.KEY_MIME)))
        try {
            decoder.configure(input, frames.surface, null, 0)
            decoder.start()
            block(decoder)
        } finally {
            decoder.release()
        }
    }

    private fun outputFormat(size: VideoSize): MediaFormat {
        val format = MediaFormat.createVideoFormat(MIME_AVC, size.width, size.height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEY_FRAME_SECONDS)
        return format
    }
}

/** One decode → draw → encode pass; [run] returns once the encoder signalled its end of stream. */
// detekt LongParameterList: the extractor, both codecs, both surfaces and the sink are the one pipeline's parts.
@Suppress("LongParameterList")
private class ScaleLoop(
    private val extractor: MediaExtractor,
    private val decoder: MediaCodec,
    private val encoder: MediaCodec,
    private val frames: DecoderOutputSurface,
    private val target: EncoderInputSurface,
    private val sink: ScaledVideoSink,
) {
    private val decoded = MediaCodec.BufferInfo()
    private val encoded = MediaCodec.BufferInfo()
    private var inputDone = false
    private var decoderDone = false
    private var lastProgress = SystemClock.elapsedRealtime()

    fun run() {
        var encoderDone = false
        while (!encoderDone) {
            if (!inputDone) feed()
            encoderDone = drain()
            if (!encoderDone && !decoderDone) render()
            if (SystemClock.elapsedRealtime() - lastProgress > STALL_MS) {
                throw IOException("video scaling made no progress in $STALL_MS ms")
            }
        }
    }

    private fun progressed() {
        lastProgress = SystemClock.elapsedRealtime()
    }

    /** Queues the next compressed sample (or the end of stream) into the decoder. */
    private fun feed() {
        val index = decoder.dequeueInputBuffer(TIMEOUT_US)
        if (index < 0) return
        val buffer = checkNotNull(decoder.getInputBuffer(index))
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) {
            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
        } else {
            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
        }
        progressed()
    }

    /** Renders one decoded frame through the scaling draw into the encoder, or passes the end of stream on. */
    private fun render() {
        val index = decoder.dequeueOutputBuffer(decoded, TIMEOUT_US)
        if (index < 0) return
        val frame = decoded.size > 0
        val time = decoded.presentationTimeUs
        val end = decoded.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        decoder.releaseOutputBuffer(index, frame)
        if (frame) {
            frames.awaitFrame()
            frames.draw()
            target.swap(time)
        }
        if (end) {
            encoder.signalEndOfInputStream()
            decoderDone = true
        }
        progressed()
    }

    /** Hands every encoded sample ready now to the sink; true once the encoder's end of stream came out. */
    private fun drain(): Boolean {
        while (true) {
            val index = encoder.dequeueOutputBuffer(encoded, if (decoderDone) TIMEOUT_US else 0L)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sink.started(encoder.outputFormat)
                index < 0 -> return false
                else -> if (write(index)) return true
            }
        }
    }

    private fun write(index: Int): Boolean {
        val buffer = checkNotNull(encoder.getOutputBuffer(index))
        val config = encoded.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        if (!config && encoded.size > 0) {
            buffer.position(encoded.offset)
            buffer.limit(encoded.offset + encoded.size)
            sink.sample(buffer, encoded)
        }
        encoder.releaseOutputBuffer(index, false)
        progressed()
        return encoded.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
        const val STALL_MS = 10_000L
    }
}
