package app.msgr.core.previews

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.LinkPreview
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The composer's preview states (MSGR-5.12-ANDROID) and the generate step behind "Generate preview". */
class PreviewDraftsTest {
    @Test
    fun `a draft offers a preview only for an https link and only while previews are on`() {
        fun from(
            draft: String,
            on: Boolean,
        ) = PreviewDrafts.onDraftChanged(PreviewDraft.NoUrl, draft, on)

        assertEquals(PreviewDraft.Available(URL), from("see $URL", true), "https link")
        assertEquals(PreviewDraft.NoUrl, from("see $URL", false), "previews off")
        assertEquals(PreviewDraft.NoUrl, from("http://x.example", true), "plain http")
        assertEquals(PreviewDraft.NoUrl, from("no link", true), "no link")
    }

    @Test
    fun `typing more around the same link keeps its state, a removed preview stays removed`() {
        val removed = PreviewDraft.Removed(URL)
        val loaded = PreviewDraft.Loaded(URL, LinkPreview(URL, "t"))

        assertEquals(removed, PreviewDrafts.onDraftChanged(removed, "see $URL now", true), "removed")
        assertEquals(loaded, PreviewDrafts.onDraftChanged(loaded, "see $URL now", true), "loaded")
        assertEquals(
            PreviewDraft.Available(OTHER),
            PreviewDrafts.onDraftChanged(removed, "see $OTHER instead", true),
            "a different link starts over",
        )
    }

    @Test
    fun `generate is allowed only from Available or Failed while previews are on`() {
        assertTrue(PreviewDrafts.canGenerate(PreviewDraft.Available(URL), true), "available")
        assertTrue(PreviewDrafts.canGenerate(PreviewDraft.Failed(URL, PreviewFailure.Timeout), true), "retry")
        listOf(
            PreviewDraft.NoUrl,
            PreviewDraft.Loading(URL),
            PreviewDraft.Loaded(URL, LinkPreview(URL)),
            PreviewDraft.Removed(URL),
        ).forEach { assertFalse(PreviewDrafts.canGenerate(it, true), "generated from $it") }
        assertFalse(PreviewDrafts.canGenerate(PreviewDraft.Available(URL), false), "generated with previews off")
    }

    @Test
    fun `only a Loaded preview whose link is still in the body is sent`() {
        val loaded = PreviewDraft.Loaded(URL, LinkPreview(URL, "t"))

        assertEquals(loaded, PreviewDrafts.toSend(loaded, "see $URL"), "loaded")
        assertEquals(null, PreviewDrafts.toSend(loaded, "the link was deleted"), "link gone")
        val unsent = listOf(PreviewDraft.Loading(URL), PreviewDraft.Failed(URL, PreviewFailure.Network))

        (unsent + PreviewDraft.Removed(URL)).forEach {
            assertEquals(null, PreviewDrafts.toSend(it, "see $URL"), "sent from $it")
        }
    }

    @Test
    fun `generate uploads the re-encoded thumbnail and names it in the preview`() {
        val clock = FakeClock()
        val transport =
            RecordingTransport(
                clock,
                mapOf(
                    URL to Scripted(body = html(image = "https://example.org/i.png")),
                    "https://example.org/i.png" to Scripted(contentType = "image/png", body = byteArrayOf(1, 2, 3)),
                ),
            )
        val uploads = mutableListOf<Pair<ByteArray, AttachmentOptions>>()
        val generator =
            LinkPreviewGenerator(
                LinkPreviewFetcher(transport, FakeResolver(mapOf("example.org" to listOf(PUBLIC_IP))), clock::read),
                reencode = { raw -> ReencodedImage(byteArrayOf(9) + raw, 40, 20) },
                upload = { source, options ->
                    uploads += source.open().use { it.readBytes() } to options
                    AttachmentUploadResult.Uploaded(POINTER, "outbox-1")
                },
            )

        val draft = generator.generate(URL)

        val loaded = draft as? PreviewDraft.Loaded
        checkNotNull(loaded) { "generate gave $draft" }
        assertEquals(LinkPreview(URL, "Example page", "An example description", POINTER), loaded.preview, "preview")
        assertEquals("outbox-1", loaded.thumbnail?.outboxFile, "outbox file")
        assertTrue(byteArrayOf(9, 1, 2, 3).contentEquals(uploads.single().first), "uploaded the re-encoded bytes")
        assertEquals(AttachmentOptions(width = 40, height = 20), uploads.single().second, "upload options")
    }

    @Test
    fun `an image that does not decode or does not upload leaves a preview without one`() {
        val clock = FakeClock()
        val routes =
            mapOf(
                URL to Scripted(body = html(image = "https://example.org/i.png")),
                "https://example.org/i.png" to Scripted(contentType = "image/png", body = byteArrayOf(1)),
            )
        val resolver = FakeResolver(mapOf("example.org" to listOf(PUBLIC_IP)))

        fun generate(
            reencode: (ByteArray) -> ReencodedImage?,
            upload: (AttachmentSource, AttachmentOptions) -> AttachmentUploadResult,
        ): PreviewDraft.Loaded {
            val fetcher = LinkPreviewFetcher(RecordingTransport(clock, routes), resolver, clock::read)
            return LinkPreviewGenerator(fetcher, reencode, upload).generate(URL) as PreviewDraft.Loaded
        }

        val undecodable = generate({ null }, { _, _ -> error("an undecodable image was uploaded") })
        val refused = generate({ ReencodedImage(it, 1, 1) }, { _, _ -> AttachmentUploadResult.NetworkUnavailable })

        listOf(undecodable, refused).forEach { loaded ->
            assertEquals(null, loaded.preview.image, "image kept")
            assertEquals(null, loaded.thumbnail, "thumbnail kept")
        }
    }

    @Test
    fun `a failed fetch is a Failed draft naming the bound`() {
        val clock = FakeClock()
        val generator =
            LinkPreviewGenerator(
                LinkPreviewFetcher(
                    RecordingTransport(clock, emptyMap()),
                    FakeResolver(mapOf("example.org" to listOf("127.0.0.1"))),
                    clock::read,
                ),
                reencode = { null },
                upload = { _, _ -> error("nothing to upload") },
            )

        assertEquals(PreviewDraft.Failed(URL, PreviewFailure.ForbiddenAddress), generator.generate(URL), "loopback")
    }

    private companion object {
        const val URL = "https://example.org/"
        const val OTHER = "https://other.example/"
        val POINTER =
            AttachmentPointer(
                attachmentId = "thumb-1",
                key = ByteArray(32),
                nonce = ByteArray(12),
                digest = ByteArray(32),
                size = 4,
                contentType = AttachmentPointer.JPEG_CONTENT_TYPE,
                width = 40,
                height = 20,
            )
    }
}
