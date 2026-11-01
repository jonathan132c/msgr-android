package app.msgr.core.attachments

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * Strips a sent GIF's metadata blocks without re-encoding it (MSGR-11.68-ANDROID), so it stays animated byte for byte
 * in every frame while no comment or XMP packet reaches the recipient. Pure JVM so it tests without an emulator.
 *
 * A GIF is a header, a logical screen descriptor (+ global color table), then a sequence of blocks ending at the
 * trailer (0x3B). The copy keeps: the header and screen descriptor with its color table; every image (descriptor,
 * local color table, LZW data); every Graphic Control Extension (frame delays, disposal, transparency); Plain Text
 * Extensions (they draw); and the NETSCAPE2.0 / ANIMEXTS1.0 Application Extension (the loop count). It drops: every
 * Comment Extension, every other Application Extension (XMP is `XMP DataXMP`, ICC profiles, vendor blocks), unknown
 * extensions, and anything after the trailer. A clean animated GIF therefore comes out byte-identical.
 *
 * Streaming: it never holds more than one block (at most 768 bytes of color table or one 255-byte sub-block) in memory,
 * so a large GIF is not buffered whole. A stream that is not a GIF, or that ends inside a block, throws [IOException]
 * — the send then fails like any unreadable attachment instead of going out unstripped. A stream that ends cleanly
 * between blocks without a trailer gets one, as decoders already assume.
 */
object GifSanitizer {
    /** [input] (a whole GIF, closed with the returned stream) with its metadata blocks dropped; read lazily. */
    fun strip(input: InputStream): InputStream = ChunkStream(input, blocks(input).iterator())

    /** Every Application Extension identifier (8 bytes) + authentication code (3 bytes) that is kept: looping only. */
    val KEPT_APPLICATIONS: Set<String> = setOf("NETSCAPE2.0", "ANIMEXTS1.0")

    private const val HEADER_BYTES = 6
    private const val SCREEN_DESCRIPTOR_BYTES = 7
    private const val IMAGE_DESCRIPTOR_BYTES = 9
    private const val APPLICATION_ID_BYTES = 11
    private const val COLOR_TABLE_FLAG = 0x80
    private const val COLOR_TABLE_SIZE_MASK = 0x07
    private const val SCREEN_FLAGS_OFFSET = 4
    private const val IMAGE_FLAGS_OFFSET = 8
    private const val IMAGE = 0x2C
    private const val EXTENSION = 0x21
    private const val TRAILER = 0x3B
    private const val GRAPHIC_CONTROL = 0xF9
    private const val PLAIN_TEXT = 0x01
    private const val APPLICATION = 0xFF
    private const val BYTE = 0xFF
    private const val RGB = 3
    private const val HEX = 16

    private fun blocks(input: InputStream): Sequence<ByteArray> = sequence {
        val header = input.exactly(HEADER_BYTES)
        val signature = String(header, Charsets.US_ASCII)
        if (signature != "GIF87a" && signature != "GIF89a") throw IOException("not a GIF")
        yield(header)
        val screen = input.exactly(SCREEN_DESCRIPTOR_BYTES)
        yield(screen)
        colorTable(screen[SCREEN_FLAGS_OFFSET].toInt())?.let { yield(input.exactly(it)) }
        while (true) {
            when (val introducer = input.read()) {
                -1, TRAILER -> {
                    yield(byteArrayOf(TRAILER.toByte()))
                    return@sequence
                }
                IMAGE -> {
                    val descriptor = input.exactly(IMAGE_DESCRIPTOR_BYTES)
                    yield(byteArrayOf(IMAGE.toByte()) + descriptor)
                    colorTable(descriptor[IMAGE_FLAGS_OFFSET].toInt())?.let { yield(input.exactly(it)) }
                    yield(input.exactly(1)) // LZW minimum code size
                    yieldAll(subBlocks(input, keep = true))
                }
                EXTENSION -> yieldAll(extension(input))
                else -> throw IOException("malformed GIF: block 0x${introducer.toString(HEX)}")
            }
        }
    }

    /** One extension after its 0x21 introducer: kept (with the introducer and label) or skipped to its terminator. */
    private fun extension(input: InputStream): Sequence<ByteArray> = sequence {
        val label = input.exactly(1)[0].toInt() and BYTE
        when (label) {
            GRAPHIC_CONTROL, PLAIN_TEXT -> {
                yield(byteArrayOf(EXTENSION.toByte(), label.toByte()))
                yieldAll(subBlocks(input, keep = true))
            }
            APPLICATION -> {
                val size = input.exactly(1)[0].toInt() and BYTE
                if (size == 0) return@sequence // an empty application extension: nothing to keep
                val id = input.exactly(size)
                val kept = size == APPLICATION_ID_BYTES && String(id, Charsets.US_ASCII) in KEPT_APPLICATIONS
                if (kept) yield(byteArrayOf(EXTENSION.toByte(), label.toByte(), size.toByte()) + id)
                yieldAll(subBlocks(input, keep = kept))
            }
            // Comment (0xFE), any other or unknown extension: dropped whole.
            else -> yieldAll(subBlocks(input, keep = false))
        }
    }

    /** Data sub-blocks up to and including the zero-length terminator; each yielded with its size byte when kept. */
    private fun subBlocks(
        input: InputStream,
        keep: Boolean,
    ): Sequence<ByteArray> = sequence {
        while (true) {
            val size = input.exactly(1)[0].toInt() and BYTE
            val data = input.exactly(size)
            if (keep) yield(byteArrayOf(size.toByte()) + data)
            if (size == 0) return@sequence
        }
    }

    /** The byte length of the color table [flags] announce, or null when they announce none. */
    private fun colorTable(flags: Int): Int? = if ((flags and COLOR_TABLE_FLAG) == 0) {
        null
    } else {
        RGB * (1 shl ((flags and COLOR_TABLE_SIZE_MASK) + 1))
    }

    /** The next [count] bytes; a loop rather than readNBytes, which Android has only from API 33 (minSdk is 26). */
    private fun InputStream.exactly(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val read = read(bytes, filled, count - filled)
            if (read < 0) throw EOFException("GIF ends inside a block")
            filled += read
        }
        return bytes
    }

    /** Serves the [chunks] as one stream; closing it closes [source]. */
    private class ChunkStream(
        private val source: InputStream,
        private val chunks: Iterator<ByteArray>,
    ) : InputStream() {
        private var current = ByteArray(0)
        private var position = 0

        override fun read(): Int {
            if (!fill()) return -1
            return current[position++].toInt() and BYTE
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = when {
            len == 0 -> 0
            !fill() -> -1
            else -> {
                val count = minOf(len, current.size - position)
                System.arraycopy(current, position, b, off, count)
                position += count
                count
            }
        }

        override fun close() = source.close()

        private fun fill(): Boolean {
            while (position >= current.size) {
                if (!chunks.hasNext()) return false
                current = chunks.next()
                position = 0
            }
            return true
        }
    }
}
