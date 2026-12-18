package app.msgr.android.messaging

import app.msgr.android.attachments.StrippedCapture
import app.msgr.android.ui.camera.CameraEditState
import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.log.Logger
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MSGR-31.22-ANDROID AC6: the production [CaptureSendPipeline] over recording fakes that append to ONE list, so the
 * order of read, flatten, strip, replace, encrypt and upload is asserted, flatten runs exactly once, and a failure
 * before the single replace leaves the stored capture byte-identical. MSGR-31.23-ANDROID AC2: a clip takes text only,
 * burned once before the strip.
 */
class CaptureSendPipelineTest {
    private class Rig(
        val video: Boolean = false,
        val flattenFails: Boolean = false,
        val stripFailsBeforeReplace: Boolean = false,
        val burnFails: Boolean = false,
        val sendOutcome: CaptureSendOutcome = CaptureSendOutcome.Enqueued,
        val sendThrows: Boolean = false,
    ) {
        val calls = mutableListOf<String>()

        /** The stored capture: `original` until a replace writes something else. */
        val original = byteArrayOf(1, 2, 3, 4)
        var stored: ByteArray = original.copyOf()
        val writes = mutableListOf<ByteArray>()
        val flattenedWith = mutableListOf<PhotoEdits>()
        val burnedWith = mutableListOf<PhotoEdits>()
        val committed = AtomicBoolean(false)
        private val flattened = byteArrayOf(9, 9, 9)
        private val logger =
            object : Logger {
                override fun info(
                    tag: String,
                    event: String,
                ) = Unit

                override fun warn(
                    tag: String,
                    event: String,
                ) = Unit

                override fun error(
                    tag: String,
                    event: String,
                    throwable: Throwable,
                ) {
                    calls += "log:$event"
                }
            }

        val pipeline =
            CaptureSendPipeline(
                isVideo = {
                    calls += "isVideo"
                    video
                },
                read = {
                    calls += "read"
                    stored.copyOf()
                },
                flatten = { bytes, edits ->
                    calls += "flatten"
                    flattenedWith += edits
                    if (flattenFails) throw IOException("photo too large to edit")
                    if (edits.isEmpty) bytes else flattened
                },
                stripPhoto = { _, photo ->
                    calls += "strip"
                    if (stripFailsBeforeReplace) throw IOException("photo metadata survived re-encoding")
                    // The one replace of the stored capture: with the bytes strip was handed (here, unchanged).
                    stored = photo.copyOf()
                    writes += photo
                    calls += "replace"
                    StrippedCapture(video = false, AttachmentOptions(width = 3, height = 1))
                },
                burnVideo = { _, list ->
                    calls += "burn"
                    burnedWith += list
                    if (burnFails) throw IOException("video burn failed")
                },
                stripVideo = {
                    calls += "stripVideo"
                    StrippedCapture(video = true, AttachmentOptions())
                },
                send = {
                    calls += "encrypt"
                    if (sendThrows) error("upload blew up")
                    calls += "upload"
                    sendOutcome
                },
                logger = logger,
                committed = committed,
            )

        fun run(edits: PhotoEdits): CaptureSendResult = runBlocking { pipeline.run("capture", edits) }
    }

    private val stroke =
        EditEntry.Stroke(listOf(NormPoint(0.1f, 0.1f), NormPoint(0.9f, 0.9f)), PenWidth.Thick, PenColour.Warn1)
    private val edits = PhotoEdits.None.withCrop(CropRatio.Square).rotated().withStroke(stroke)

    @Test
    fun `edits made but never sent leave the stored capture byte-identical`() {
        val rig = Rig()
        val state = CameraEditState()

        // Every edit tool at work: a crop, a turn and three strokes. They live in the edit list only; nothing runs
        // (no read, no flatten, no write) until Send hands the list to the pipeline.
        state.selectRatio(CropRatio.Square)
        state.rotate()
        repeat(3) { state.addStroke(listOf(NormPoint(0.1f, 0.1f), NormPoint(0.2f * (it + 1), 0.5f))) }

        assertEquals(3, state.edits.strokes.size, "strokes made: ${state.edits}")
        assertTrue(rig.writes.isEmpty(), "writes without a send: ${rig.writes}")
        assertArrayEquals(rig.original, rig.stored, "stored bytes after edits that were not sent")
        assertEquals(emptyList<String>(), rig.calls, "no step ran")
    }

    @Test
    fun `a send reads then flattens once then strips then replaces then encrypts then uploads`() {
        val rig = Rig()

        val result = rig.run(edits)

        assertEquals(CaptureSendOutcome.Enqueued, result.outcome, "outcome")
        assertEquals(
            listOf("isVideo", "read", "flatten", "strip", "replace", "encrypt", "upload"),
            rig.calls,
            "call order",
        )
        assertEquals(1, rig.calls.count { it == "flatten" }, "flatten count in ${rig.calls}")
        assertTrue(rig.calls.indexOf("flatten") < rig.calls.indexOf("strip"), "flatten before strip in ${rig.calls}")
        assertTrue(rig.calls.indexOf("strip") < rig.calls.indexOf("encrypt"), "strip before encrypt in ${rig.calls}")
        assertTrue(result.editsCommitted, "the edits are in the stored capture")
        assertEquals(listOf(9.toByte()), rig.stored.distinct(), "the stored capture is the flattened one")
    }

    @Test
    fun `a flatten that fails leaves the stored capture byte-identical and nothing committed`() {
        val rig = Rig(flattenFails = true)

        val result = rig.run(edits)

        assertEquals(CaptureSendOutcome.Failed, result.outcome, "outcome")
        assertFalse(result.editsCommitted, "committed after a failed flatten")
        assertArrayEquals(rig.original, rig.stored, "stored bytes after a failed flatten")
        assertTrue(rig.writes.isEmpty(), "writes: ${rig.writes}")
        assertFalse("encrypt" in rig.calls, "nothing encrypted after a failed flatten: ${rig.calls}")
    }

    @Test
    fun `a strip that fails before the replace leaves the stored capture byte-identical and nothing committed`() {
        val rig = Rig(stripFailsBeforeReplace = true)

        val result = rig.run(edits)

        assertEquals(CaptureSendOutcome.Failed, result.outcome, "outcome")
        assertFalse(result.editsCommitted, "committed after a failed strip")
        assertArrayEquals(rig.original, rig.stored, "stored bytes after a failed strip")
        assertTrue(rig.writes.isEmpty(), "writes: ${rig.writes}")
        assertEquals(listOf("isVideo", "read", "flatten", "strip", "log:capture_strip_failed"), rig.calls, "calls")
    }

    @Test
    fun `an upload that fails after the replace reports the edits committed and a retry flattens none again`() {
        val rig = Rig(sendOutcome = CaptureSendOutcome.Failed)

        val first = rig.run(edits)

        assertEquals(CaptureSendOutcome.Failed, first.outcome, "first outcome")
        assertTrue(first.editsCommitted, "the stored capture already carries the edits")

        // The route clears the edits once they are committed, so the retry carries PhotoEdits.None.
        rig.calls.clear()
        val retry = rig.run(PhotoEdits.None)

        assertEquals(CaptureSendOutcome.Failed, retry.outcome, "retry outcome")
        assertEquals(1, rig.calls.count { it == "flatten" }, "flatten on the retry: ${rig.calls}")
        assertTrue(rig.flattenedWith.last().isEmpty, "the retry flattened ${rig.flattenedWith.last()}, old edits")
        assertEquals(listOf(9.toByte()), rig.stored.distinct(), "the retry did not draw the edits a second time")
    }

    @Test
    fun `a send that throws after the replace still leaves the shared committed flag set`() {
        val rig = Rig(sendThrows = true)

        assertThrows(IllegalStateException::class.java) { rig.run(edits) }

        assertTrue(rig.committed.get(), "the flag the runtime reads for its failure answer")
    }

    private val text = EditEntry.Text(1L, "Hi", NormPoint(0.5f, 0.5f), 2f)

    @Test
    fun `a video with crop, rotate, stroke or blur edits is still refused before any burn, strip or encryption`() {
        // MSGR-31.9-ANDROID: a blur entry is not text, so a clip carrying one (the toolbar never offers it) is refused.
        val blurred = PhotoEdits.None.withText(text).withBlurs(listOf(NormRect(0.1f, 0.1f, 0.4f, 0.4f)))
        val inked = PhotoEdits.None.withText(text).withStroke(stroke)
        listOf(edits, PhotoEdits.None.withText(text).rotated(), inked, blurred)
            .forEach { refused ->
                val rig = Rig(video = true)

                val result = rig.run(refused)

                assertEquals(CaptureSendOutcome.Failed, result.outcome, "outcome for $refused")
                assertFalse(result.editsCommitted, "committed for $refused")
                assertEquals(listOf("isVideo", "log:capture_strip_failed"), rig.calls, "calls for $refused")
                assertTrue(rig.writes.isEmpty(), "writes: ${rig.writes}")
            }
    }

    @Test
    fun `a video with text only is burned once, committed, then stripped, encrypted and uploaded`() {
        val rig = Rig(video = true)

        val result = rig.run(PhotoEdits.None.withText(text))

        assertEquals(CaptureSendOutcome.Enqueued, result.outcome, "outcome")
        assertEquals(listOf("isVideo", "burn", "stripVideo", "encrypt", "upload"), rig.calls, "call order")
        assertTrue(result.editsCommitted, "the stored clip carries the text")
        assertEquals(1, rig.burnedWith.size, "burns: ${rig.burnedWith}")
        assertEquals(listOf(text), rig.burnedWith.single().texts, "what was burned")
    }

    @Test
    fun `a burn that throws leaves nothing committed and never strips or encrypts`() {
        val rig = Rig(video = true, burnFails = true)

        val result = rig.run(PhotoEdits.None.withText(text))

        assertEquals(CaptureSendOutcome.Failed, result.outcome, "outcome")
        assertFalse(result.editsCommitted, "committed after a failed burn")
        assertEquals(listOf("isVideo", "burn", "log:capture_strip_failed"), rig.calls, "calls")
    }

    @Test
    fun `an upload failing after the burn reports committed, so the retry sends None and burns nothing`() {
        val rig = Rig(video = true, sendOutcome = CaptureSendOutcome.Failed)

        val first = rig.run(PhotoEdits.None.withText(text))

        assertEquals(CaptureSendOutcome.Failed, first.outcome, "first outcome")
        assertTrue(first.editsCommitted, "the stored clip already carries the text")

        rig.calls.clear()
        val retry = rig.run(PhotoEdits.None)

        assertEquals(CaptureSendOutcome.Failed, retry.outcome, "retry outcome")
        assertEquals(listOf("isVideo", "stripVideo", "encrypt", "upload"), rig.calls, "the retry burns nothing")
        assertEquals(1, rig.burnedWith.size, "burns across both runs: ${rig.burnedWith}")
    }

    @Test
    fun `a video without edits strips and sends as before`() {
        val rig = Rig(video = true)

        val result = rig.run(PhotoEdits.None)

        assertEquals(CaptureSendOutcome.Enqueued, result.outcome, "outcome")
        assertEquals(listOf("isVideo", "stripVideo", "encrypt", "upload"), rig.calls, "calls")
    }
}
