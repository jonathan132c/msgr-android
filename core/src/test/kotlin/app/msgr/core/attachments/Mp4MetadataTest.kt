package app.msgr.core.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * MSGR-31.19-ANDROID: the box walker behind the video send's "no creation time, no location" proof, over synthetic
 * boxes (no media payload): version 0 and 1 time boxes, a moov before and after the mdat, a 64-bit box size, and
 * every box [Mp4Metadata.requireClean] refuses.
 */
class Mp4MetadataTest {
    @TempDir
    lateinit var dir: File

    private fun box(
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray {
        val length = 8 + payload.size
        val name = type.toByteArray(Charsets.ISO_8859_1)
        return ByteBuffer.allocate(length).putInt(length).put(name).put(payload).array()
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach(out::write)
        return out.toByteArray()
    }

    /** A time box: version [version], flags 0, then creation and modification [time] (4 or 8 bytes each). */
    private fun timed(
        type: String,
        version: Int,
        time: Long,
    ): ByteArray {
        val width = if (version == 1) 8 else 4
        val body = ByteBuffer.allocate(4 + 2 * width + 8).put(version.toByte()).put(ByteArray(3))
        repeat(2) { if (width == 8) body.putLong(time) else body.putInt(time.toInt()) }
        body.put(ByteArray(8) { 0x7F })
        return box(type, body.array())
    }

    private fun file(vararg parts: ByteArray): File {
        val clip = File(dir, "clip-${dir.list().orEmpty().size}.mp4")
        clip.writeBytes(concat(*parts))
        return clip
    }

    private val ftyp = box("ftyp", "isom".toByteArray() + ByteArray(8))
    private val mdat = box("mdat", ByteArray(64) { 0x11 })

    private fun moov(
        vararg extra: ByteArray,
        mvhdVersion: Int = 0,
        time: Long = SHOT,
    ) = box(
        "moov",
        concat(
            timed("mvhd", mvhdVersion, time),
            box("trak", concat(timed("tkhd", 0, time), box("mdia", timed("mdhd", 1, time)))),
            *extra,
        ),
    )

    @Test
    fun `boxes lists every box path, the media payload skipped`() {
        val clip = file(ftyp, moov(), mdat)

        val expected =
            listOf("ftyp", "moov", "moov/mvhd", "moov/trak", "moov/trak/tkhd", "moov/trak/mdia", "moov/trak/mdia/mdhd")
        assertEquals(expected + "mdat", Mp4Metadata.boxes(clip), "the box paths")
    }

    @Test
    fun `zeroTimes clears the creation and modification time of version 0 and 1 boxes and nothing else`() {
        val clip = file(ftyp, moov(), mdat)
        val before = clip.readBytes()

        val changed = Mp4Metadata.zeroTimes(clip)

        assertEquals(3, changed, "time boxes changed")
        Mp4Metadata.requireClean(clip)
        val after = clip.readBytes()
        assertEquals(before.size, after.size, "the file length")
        val differing = before.indices.count { before[it] != after[it] }
        // mvhd v0 and tkhd v0 hold 4 + 4 time bytes each, mdhd v1 8 + 8; only those may change (at most 32 of them).
        assertTrue(differing in 1..MAX_TIME_BYTES, "bytes changed: $differing")
        assertEquals(before.drop(before.size - 64).toList(), after.drop(after.size - 64).toList(), "the mdat payload")
    }

    @Test
    fun `a moov after the mdat is walked and cleaned too`() {
        val clip = file(ftyp, mdat, moov(mvhdVersion = 1))

        assertEquals(3, Mp4Metadata.zeroTimes(clip), "time boxes changed")
        Mp4Metadata.requireClean(clip)
    }

    @Test
    fun `requireClean refuses a creation time left in the file`() {
        val clip = file(ftyp, moov(), mdat)

        val failure = assertThrows(IOException::class.java) { Mp4Metadata.requireClean(clip) }

        assertTrue("mvhd" in failure.message.orEmpty(), "the refusal names the box: ${failure.message}")
    }

    @Test
    fun `requireClean refuses each identifying box and accepts the same file without it`() {
        val refused = listOf("udta", "meta", "©xyz", "loci", "XMP_", "uuid")
        val cleanMoov = moov(time = 0)
        assertFalse(runCatching { Mp4Metadata.requireClean(file(ftyp, cleanMoov, mdat)) }.isFailure, "a clean clip")

        refused.forEach { type ->
            val inMoov = file(ftyp, moov(box(type, ByteArray(12)), time = 0), mdat)
            val topLevel = file(ftyp, cleanMoov, box(type, ByteArray(12)), mdat)
            listOf(inMoov, topLevel).forEach { clip ->
                val refusal = { Mp4Metadata.requireClean(clip) }
                val failure = assertThrows(IOException::class.java, refusal, "$type accepted")
                assertTrue(type in failure.message.orEmpty(), "the refusal names $type: ${failure.message}")
            }
        }
    }

    @Test
    fun `blankMetadata turns each identifying box into a zeroed free box of the same size, leaving the rest`() {
        val payload = "com.android.version 15".toByteArray()
        val clip = file(ftyp, moov(box("meta", payload), time = 0), box("udta", payload), mdat)
        val before = clip.readBytes()
        assertThrows(IOException::class.java) { Mp4Metadata.requireClean(clip) }

        val blanked = Mp4Metadata.blankMetadata(clip)

        assertEquals(2, blanked, "boxes blanked")
        Mp4Metadata.requireClean(clip)
        val after = clip.readBytes()
        assertEquals(before.size, after.size, "the file length")
        val boxes = Mp4Metadata.boxes(clip)
        assertTrue("moov/free" in boxes, "the moov's meta box became free: $boxes")
        val text = String(after, Charsets.ISO_8859_1)
        assertFalse("com.android.version" in text, "a blanked payload survived")
        assertEquals(before.drop(before.size - 64).toList(), after.drop(after.size - 64).toList(), "the mdat payload")
    }

    @Test
    fun `a 64 bit box size and a box that runs to the end of the file are read`() {
        val large =
            ByteBuffer.allocate(16 + 4).putInt(1).put("free".toByteArray()).putLong(20).putInt(7).array()
        val toEnd = ByteBuffer.allocate(8 + 5).putInt(0).put("mdat".toByteArray()).put(ByteArray(5)).array()
        val clip = file(ftyp, large, moov(time = 0), toEnd)

        assertEquals(listOf("ftyp", "free", "moov"), Mp4Metadata.boxes(clip).take(3), "the order")
        assertEquals("mdat", Mp4Metadata.boxes(clip).last(), "the last box")
        Mp4Metadata.requireClean(clip)
    }

    @Test
    fun `a box that claims more bytes than the file has is an IOException, not a wrong answer`() {
        val lying = ByteBuffer.allocate(8).putInt(500).put("moov".toByteArray()).array()

        assertThrows(IOException::class.java) { Mp4Metadata.boxes(file(ftyp, lying)) }
    }

    private companion object {
        /** Seconds since 1904: any non-zero value will do. */
        const val SHOT = 1_000_000_000L
        const val MAX_TIME_BYTES = 4 + 4 + 4 + 4 + 8 + 8
    }
}
