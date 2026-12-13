package app.msgr.core.attachments

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * MSGR-31.19-ANDROID: a plain `java.io` walker over an MP4's box tree, for the one thing a re-mux cannot do alone.
 * MediaMuxer drops the source's `udta` / location boxes, but it stamps `creation_time` = now into mvhd, tkhd and mdhd,
 * so a re-muxed clip would still say when it was shot, and it writes its own `moov/meta`. [zeroTimes] writes zeros
 * over the times, [blankMetadata] turns metadata boxes into same-size `free` boxes, and [requireClean] is the check
 * that nothing identifying survived (a location box, an XMP box, a non-zero time). Pure JVM, so the box rules test
 * without a device; it reads boxes through a seekable file and never loads the media payload.
 */
object Mp4Metadata {
    /** Boxes that hold other boxes this walker needs to see; `udta` and `meta` are refused, never descended. */
    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "dinf", "edts", "mvex", "moof", "traf")

    /** Boxes whose presence is refused: user data, metadata, QuickTime location, 3GPP location, XMP and `uuid`. */
    private val REFUSED = setOf("udta", "meta", "©xyz", "loci", "XMP_", "uuid")

    /** The boxes that carry a creation and a modification time. */
    private val TIMED = setOf("mvhd", "tkhd", "mdhd")

    private const val HEADER = 8L
    private const val LARGE_HEADER = 16L
    private const val MAX_DEPTH = 12
    private const val TYPE_BYTES = 4

    /** A box whose 32-bit size reads 1 carries its real size as 8 more bytes after the type. */
    private const val LARGE_SIZE_BYTES = 8
    private const val BYTE_MASK = 0xFFL
    private const val BITS_PER_BYTE = 8
    private const val VERSION_FLAGS = 4L

    /** What a blanked metadata box becomes: ISO-BMFF's free-space box, skipped by every reader. */
    private const val FREE = "free"
    private const val ZERO_CHUNK = 64 * 1024

    /** A version 0 time is 4 bytes wide, a version 1 time 8; creation and modification are one of each. */
    private const val TIME_V0_BYTES = 4
    private const val TIME_V1_BYTES = 8

    private class Box(
        val path: String,
        val type: String,
        val start: Long,
        val payload: Long,
        val end: Long,
    )

    /** Every box of [file] as a slash path ("moov/trak/mdia/mdhd"), in file order. */
    fun boxes(file: File): List<String> = RandomAccessFile(file, "r").use { walk(it).map(Box::path) }

    /**
     * Writes zero over the creation and modification time of every mvhd, tkhd and mdhd (version 0 and 1); returns how
     * many boxes were changed. The rest of the file is untouched, so the clip plays exactly as before.
     */
    fun zeroTimes(file: File): Int = RandomAccessFile(file, "rw").use { raf ->
        val timed = walk(raf).filter { it.type in TIMED }
        timed.forEach { box ->
            val length = timeBytes(raf, box)
            raf.seek(box.payload + VERSION_FLAGS)
            raf.write(ByteArray(length))
        }
        timed.size
    }

    /**
     * Turns every refused box (`udta`, `meta`, `©xyz`, `loci`, `XMP_`, `uuid`) into a `free` box of the same size with
     * a zeroed payload; returns how many were blanked. MediaMuxer writes its own `moov/meta` (the writer's key/value
     * metadata, e.g. the platform version) into every clip it makes, so a re-muxed clip carries one even though no
     * metadata was copied. Sizes never change, so every chunk offset stays valid and the clip plays as before.
     */
    fun blankMetadata(file: File): Int = RandomAccessFile(file, "rw").use { raf ->
        val refused = walk(raf).filter { it.type in REFUSED }
        refused.forEach { box ->
            raf.seek(box.start + TYPE_BYTES)
            raf.write(FREE.toByteArray(Charsets.ISO_8859_1))
            raf.seek(box.payload)
            var left = box.end - box.payload
            val zeros = ByteArray(minOf(left, ZERO_CHUNK.toLong()).toInt())
            while (left > 0) {
                val count = minOf(left, zeros.size.toLong()).toInt()
                raf.write(zeros, 0, count)
                left -= count
            }
        }
        refused.size
    }

    /**
     * Throws [IOException] when [file] still carries something that identifies where or when it was shot: a refused
     * box (`udta`, `meta`, `©xyz`, `loci`, `XMP_`, `uuid`) or a non-zero creation or modification time.
     */
    fun requireClean(file: File) {
        RandomAccessFile(file, "r").use { raf ->
            walk(raf).forEach { box ->
                if (box.type in REFUSED) throw IOException("mp4 metadata box ${box.type}")
                if (box.type in TIMED && times(raf, box).any { it != 0L }) {
                    throw IOException("mp4 ${box.type} carries a time")
                }
            }
        }
    }

    /** The creation and modification time of a mvhd/tkhd/mdhd [box]. */
    private fun times(
        raf: RandomAccessFile,
        box: Box,
    ): List<Long> {
        val width = timeBytes(raf, box) / 2
        raf.seek(box.payload + VERSION_FLAGS)
        return List(2) { readUnsigned(raf, width) }
    }

    /** How many bytes the two times take: 8 for a version 0 box (4 + 4), 16 for version 1 (8 + 8). */
    private fun timeBytes(
        raf: RandomAccessFile,
        box: Box,
    ): Int {
        raf.seek(box.payload)
        val length = 2 * if (raf.read() == 1) TIME_V1_BYTES else TIME_V0_BYTES
        if (box.payload + VERSION_FLAGS + length > box.end) throw IOException("mp4 ${box.type} too short")
        return length
    }

    private fun readUnsigned(
        raf: RandomAccessFile,
        width: Int,
    ): Long {
        var value = 0L
        repeat(width) { value = (value shl BITS_PER_BYTE) or (raf.read().toLong() and BYTE_MASK) }
        return value
    }

    private fun walk(raf: RandomAccessFile): List<Box> {
        val out = mutableListOf<Box>()
        walk(raf, 0L, raf.length(), Level("", 0), out)
        return out
    }

    /** Where a walk is: the slash path of the box it is inside (empty at the top) and how deep that is. */
    private class Level(
        val path: String,
        val depth: Int,
    )

    private fun walk(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        inside: Level,
        out: MutableList<Box>,
    ) {
        if (inside.depth > MAX_DEPTH) throw IOException("mp4 boxes nested too deep")
        var at = start
        while (at + HEADER <= end) {
            raf.seek(at)
            val size32 = readUnsigned(raf, TYPE_BYTES)
            val type = ByteArray(TYPE_BYTES).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
            var header = HEADER
            val size =
                when (size32) {
                    0L -> end - at
                    1L -> {
                        header = LARGE_HEADER
                        readUnsigned(raf, LARGE_SIZE_BYTES)
                    }
                    else -> size32
                }
            if (size < header || at + size > end) throw IOException("mp4 box $type has size $size")
            val path = if (inside.path.isEmpty()) type else "${inside.path}/$type"
            out += Box(path, type, at, at + header, at + size)
            if (type in CONTAINERS) walk(raf, at + header, at + size, Level(path, inside.depth + 1), out)
            at += size
        }
    }
}
