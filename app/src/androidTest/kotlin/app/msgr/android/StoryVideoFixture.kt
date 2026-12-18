// ISO-BMFF atom fields and codec fixture samples use literal format constants, not application design values.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

/**
 * A short AVC/AAC MP4 generated entirely in memory by the platform encoders. No plaintext fixture is written to
 * disk. The tiny ISO-BMFF fixture muxer uses one chunk per track, constant sample durations and no B frames.
 */
internal object StoryVideoFixture {
    private const val EDGE = 64
    private const val FPS = 30
    private const val FRAMES = 45
    private const val AUDIO_RATE = 44_100
    private const val AUDIO_SAMPLES = 1024
    private const val AUDIO_BLOCKS = 65
    private const val BIT_RATE = 64_000
    private const val TIMEOUT_US = 10_000L

    // Bounds the whole encode; a 1080p clip (MSGR-31.19's scaling proof) on a software encoder needs more than 64x64.
    private const val DEADLINE_MS = 30_000L
    private const val MILLION = 1_000_000L
    private const val DURATION_MS = 1500
    private const val MS_PER_SECOND = 1000
    private const val TONE_HZ = 440.0
    private const val AMPLITUDE = 8000

    /**
     * The clip at [width] x [height] (default a 64x64 square). With [rotation] (0, 90, 180 or 270, MSGR-31.23-ANDROID)
     * its video track carries the display matrix of a camera clip shot sideways; the default writes exactly what it did.
     * It reports [durationMs] as its length (MSGR-23.8-ANDROID: the 30 s and 31 s story limits). A non-default length
     * keeps the same 45 frames and stretches their timing in the container (timescale 45,000, [durationMs] per frame),
     * so a 31 s clip costs no more to encode than a 1.5 s one.
     */
    fun mp4(
        width: Int = EDGE,
        height: Int = EDGE,
        rotation: Int = 0,
        durationMs: Int = DURATION_MS,
    ): ByteArray {
        val videoFormat = MediaFormat.createVideoFormat("video/avc", width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        val video = encode(videoFormat, FRAMES, { it * MILLION / FPS }) {
            ByteArray(width * height * 3 / 2) { position -> if (position < width * height) 80 else 128.toByte() }
        }
        val audioFormat = MediaFormat.createAudioFormat("audio/mp4a-latm", AUDIO_RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        }
        val audio = encode(audioFormat, AUDIO_BLOCKS, { it * AUDIO_SAMPLES * MILLION / AUDIO_RATE }) { block ->
            ByteBuffer.allocate(AUDIO_SAMPLES * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                repeat(AUDIO_SAMPLES) { index ->
                    val phase = (block * AUDIO_SAMPLES + index).toDouble() / AUDIO_RATE * TONE_HZ * 2 * Math.PI
                    putShort((sin(phase) * AMPLITUDE).toInt().toShort())
                }
            }.array()
        }
        val videoSamples = video.samples.map { it.copy(bytes = avccSample(it.bytes)) }
        val ftyp = atom("ftyp") {
            writeBytes("isom")
            writeInt(0)
            writeBytes("isommp42")
        }
        val videoOffset = ftyp.size + 8
        val audioOffset = videoOffset + videoSamples.sumOf { it.bytes.size }
        val mdat = atom("mdat") { (videoSamples + audio.samples).forEach { write(it.bytes) } }
        val stretched = durationMs != DURATION_MS
        val videoScale = if (stretched) FRAMES * MS_PER_SECOND else FPS
        val frameTicks = if (stretched) durationMs else 1
        val moov = atom("moov") {
            write(movieHeader(durationMs))
            write(
                track(
                    video.copy(samples = videoSamples),
                    1,
                    videoScale,
                    frameTicks,
                    videoOffset,
                    Frame(width, height),
                    durationMs,
                    rotation,
                ),
            )
            write(track(audio, 2, AUDIO_RATE, AUDIO_SAMPLES, audioOffset, frame = null, movieDurationMs = durationMs))
        }
        return ftyp + mdat + moov
    }

    private data class Frame(val width: Int, val height: Int)
    private data class Sample(val bytes: ByteArray, val sync: Boolean)
    private data class Encoded(val format: MediaFormat, val samples: List<Sample>)

    @Suppress("LongMethod") // One bounded encoder input/output drain; every path releases the codec in finally.
    private fun encode(
        format: MediaFormat,
        count: Int,
        timestamp: (Long) -> Long,
        input: (Int) -> ByteArray,
    ): Encoded {
        val codec = MediaCodec.createEncoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val deadline = SystemClock.elapsedRealtime() + DEADLINE_MS
            val info = MediaCodec.BufferInfo()
            val samples = mutableListOf<Sample>()
            var outputFormat: MediaFormat? = null
            var queued = 0
            var ended = false
            while (!ended) {
                check(SystemClock.elapsedRealtime() < deadline) { "story fixture encoder completion timed out" }
                if (queued <= count) {
                    val index = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val bytes = if (queued == count) ByteArray(0) else input(queued)
                        val buffer = checkNotNull(codec.getInputBuffer(index)).apply { clear() }
                        // A codec's buffer can be laid out for a padded height; the fixture's content is flat colour.
                        val length = minOf(bytes.size, buffer.remaining())
                        buffer.put(bytes, 0, length)
                        val flags = if (queued == count) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                        codec.queueInputBuffer(index, 0, length, timestamp(queued.toLong()), flags)
                        queued++
                    }
                }
                when (val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outputFormat = codec.outputFormat
                    in 0..Int.MAX_VALUE -> {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val bytes = ByteArray(info.size)
                            checkNotNull(codec.getOutputBuffer(index)).duplicate().apply {
                                position(info.offset)
                                get(bytes)
                            }
                            samples += Sample(bytes, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                        }
                        ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(index, false)
                    }
                }
            }
            return Encoded(checkNotNull(outputFormat), samples)
        } finally {
            codec.release()
        }
    }

    private fun movieHeader(durationMs: Int): ByteArray = atom("mvhd") {
        ints(0, 0, 0, MS_PER_SECOND, durationMs, 0x10000)
        writeShort(0x100)
        write(ByteArray(10))
        matrix()
        write(ByteArray(24))
        writeInt(3)
    }

    @Suppress("LongParameterList") // Independent MP4 track fields, kept explicit in this fixture-only atom writer.
    private fun track(
        data: Encoded,
        id: Int,
        timescale: Int,
        duration: Int,
        offset: Int,
        frame: Frame?,
        movieDurationMs: Int,
        rotation: Int = 0,
    ): ByteArray =
        atom("trak") {
            val video = frame != null
            write(
                atom("tkhd") {
                    ints(7, 0, 0, id, 0, movieDurationMs)
                    write(ByteArray(8))
                    shorts(0, 0, if (video) 0 else 0x100, 0)
                    matrix(if (video) rotation else 0)
                    ints((frame?.width ?: 0) shl 16, (frame?.height ?: 0) shl 16)
                },
            )
            write(
                atom("mdia") {
                    write(
                        atom("mdhd") {
                            ints(0, 0, 0, timescale, data.samples.size * duration)
                            shorts(0x55C4, 0)
                        },
                    )
                    write(
                        atom("hdlr") {
                            ints(0, 0)
                            writeBytes(if (video) "vide" else "soun")
                            write(ByteArray(13))
                        },
                    )
                    write(
                        atom("minf") {
                            val header = if (video) {
                                atom("vmhd") {
                                    writeInt(1)
                                    write(ByteArray(8))
                                }
                            } else {
                                atom("smhd") { ints(0, 0) }
                            }
                            write(header)
                            write(
                                atom("dinf") {
                                    write(
                                        atom("dref") {
                                            ints(0, 1)
                                            write(atom("url ") { writeInt(1) })
                                        },
                                    )
                                },
                            )
                            write(sampleTable(data, duration, offset, frame))
                        },
                    )
                },
            )
        }

    private fun sampleTable(data: Encoded, duration: Int, offset: Int, frame: Frame?): ByteArray = atom("stbl") {
        val video = frame != null
        write(
            atom("stsd") {
                ints(0, 1)
                write(sampleEntry(data.format, frame))
            },
        )
        write(atom("stts") { ints(0, 1, data.samples.size, duration) })
        write(atom("stsc") { ints(0, 1, 1, data.samples.size, 1) })
        write(
            atom("stsz") {
                ints(0, 0, data.samples.size)
                data.samples.forEach { writeInt(it.bytes.size) }
            },
        )
        write(atom("stco") { ints(0, 1, offset) })
        if (video) {
            write(
                atom("stss") {
                    val sync = data.samples.indices.filter { data.samples[it].sync }
                    ints(0, sync.size)
                    sync.forEach { writeInt(it + 1) }
                },
            )
        }
    }

    private fun sampleEntry(format: MediaFormat, frame: Frame?): ByteArray = if (frame != null) {
        atom("avc1") {
            write(ByteArray(6))
            writeShort(1)
            write(ByteArray(16))
            shorts(frame.width, frame.height)
            ints(0x480000, 0x480000, 0)
            writeShort(1)
            write(ByteArray(32))
            shorts(24, -1)
            val sps = nals(csd(format, "csd-0")).first { it[0].toInt() and 31 == 7 }
            val pps = nals(csd(format, "csd-1")).first { it[0].toInt() and 31 == 8 }
            write(
                atom("avcC") {
                    writeByte(1)
                    write(sps, 1, 3)
                    writeByte(255)
                    writeByte(225)
                    writeShort(sps.size)
                    write(sps)
                    writeByte(1)
                    writeShort(pps.size)
                    write(pps)
                },
            )
        }
    } else {
        atom("mp4a") {
            write(ByteArray(6))
            writeShort(1)
            write(ByteArray(8))
            shorts(1, 16)
            ints(0, AUDIO_RATE shl 16)
            write(
                atom("esds") {
                    val audioConfig = csd(format, "csd-0")
                    val decoder = payload {
                        writeByte(0x40)
                        writeByte(0x15)
                        write(ByteArray(3))
                        ints(BIT_RATE, BIT_RATE)
                        writeByte(5)
                        writeByte(audioConfig.size)
                        write(audioConfig)
                    }
                    val es = payload {
                        writeShort(2)
                        writeByte(0)
                        writeByte(4)
                        writeByte(decoder.size)
                        write(decoder)
                        writeByte(6)
                        writeByte(1)
                        writeByte(2)
                    }
                    writeInt(0)
                    writeByte(3)
                    writeByte(es.size)
                    write(es)
                },
            )
        }
    }

    private fun csd(format: MediaFormat, name: String): ByteArray = checkNotNull(format.getByteBuffer(name)).duplicate().let {
        ByteArray(it.remaining()).also(it::get)
    }

    private fun nals(bytes: ByteArray): List<ByteArray> {
        val starts = mutableListOf<Pair<Int, Int>>()
        var index = 0
        while (index + 3 <= bytes.size) {
            val length = when {
                index + 4 <= bytes.size &&
                    bytes[index] == 0.toByte() &&
                    bytes[index + 1] == 0.toByte() &&
                    bytes[index + 2] == 0.toByte() &&
                    bytes[index + 3] == 1.toByte() -> 4
                bytes[index] == 0.toByte() && bytes[index + 1] == 0.toByte() && bytes[index + 2] == 1.toByte() -> 3
                else -> 0
            }
            if (length > 0) {
                starts += index to length
                index += length
            } else {
                index++
            }
        }
        return starts.mapIndexed { at, (start, prefix) -> bytes.copyOfRange(start + prefix, starts.getOrNull(at + 1)?.first ?: bytes.size) }
    }

    private fun avccSample(bytes: ByteArray): ByteArray = payload {
        nals(bytes).forEach {
            writeInt(it.size)
            write(it)
        }
    }

    /** The unity matrix, or (MSGR-31.23-ANDROID) the one a camera writes for a clip to be shown turned by [rotation]. */
    private fun DataOutputStream.matrix(rotation: Int = 0) {
        val (a, b) =
            when (rotation) {
                90 -> 0 to 0x10000
                180 -> -0x10000 to 0
                270 -> 0 to -0x10000
                else -> 0x10000 to 0
            }
        // [a b u / c d v / x y w]: a quarter turn is (a, b) = (0, 1) with (c, d) = (-b, a).
        listOf(a, b, 0, -b, a, 0, 0, 0, 0x40000000).forEach(::writeInt)
    }

    private fun DataOutputStream.ints(vararg values: Int) {
        values.forEach(::writeInt)
    }

    private fun DataOutputStream.shorts(vararg values: Int) {
        values.forEach(::writeShort)
    }

    private fun atom(type: String, body: DataOutputStream.() -> Unit): ByteArray {
        val bytes = payload(body)
        return payload {
            writeInt(bytes.size + 8)
            writeBytes(type)
            write(bytes)
        }
    }

    private fun payload(body: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also {
        DataOutputStream(it).use(body)
    }.toByteArray()
}
