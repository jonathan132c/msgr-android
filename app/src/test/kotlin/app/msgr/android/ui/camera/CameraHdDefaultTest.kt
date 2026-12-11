package app.msgr.android.ui.camera

import app.msgr.android.attachments.AttachmentBitmaps
import app.msgr.android.attachments.CaptureMediaStripper
import app.msgr.android.device.MapPreferences
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.messaging.SettingsHdDefaultCache
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.attachments.VideoSize
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.config.ConfigClient
import app.msgr.core.config.HdDefaults
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * MSGR-31.7-ANDROID AC1 and AC2 through the production path with only the network stubbed: GET /config over a stub
 * transport -> :core's HdDefaults -> the cache adapter over the real MsgrSettingsStore (an in-memory SharedPreferences)
 * -> the review's CameraSendState -> the send plan's hd -> CaptureQuality -> the strip's photo edge and clip target.
 */
class CameraHdDefaultTest {
    private val prefs = MapPreferences()
    private var reply: () -> HttpResponse = { throw IOException("offline") }
    private val requests = mutableListOf<HttpRequest>()
    private val transport =
        object : HttpTransport {
            override fun execute(request: HttpRequest): HttpResponse {
                requests += request
                return reply()
            }
        }
    private val mara = ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 2)
    private val all = SendSheetRules.targets(listOf(mara), emptyList(), "aci-self")

    /** A launch: a NEW store over the same stored settings, as a new process would have, then its fetch. */
    private fun launch(): HdDefaults {
        val cache = SettingsHdDefaultCache(MsgrSettingsStore(prefs))
        return HdDefaults(ConfigClient(transport), cache)
    }

    private fun answer(
        status: Int,
        body: String,
    ) {
        reply = { HttpResponse(status, body) }
    }

    private fun config(hd: Boolean) = answer(200, """{"media":{"hdDefault":$hd}}""")

    /** What a review screen opens with: the stored default from a fresh store, as the route seeds it. */
    private fun reviewState(): CameraSendState {
        val cached = MsgrSettingsStore(prefs).mediaHdDefault()
        return CameraSendState(hdDefault = HdDefaults.resolve(fetched = null, cached = cached))
    }

    private fun photoSample(quality: CaptureQuality): Int {
        val edge = CaptureMediaStripper.photoEdge(quality)
        return AttachmentBitmaps.sampleSize(PHOTO_W, PHOTO_H, edge)
    }

    private fun send(state: CameraSendState): CaptureQuality {
        state.toggle("chat:mara")
        val plan = checkNotNull(state.begin(all)) { "begin refused with a chat picked" }
        return CaptureQuality.of(plan.hd)
    }

    @Test
    fun `AC1 config on starts HD on and sends the original resolution`() {
        config(true)
        launch().refresh()

        val state = reviewState()

        assertEquals(true, state.hd, "HD at the start with hdDefault true")
        val quality = send(state)
        assertEquals(CaptureQuality.Original, quality, "the quality the strip is given")
        assertEquals(1, photoSample(quality), "the photo's inSampleSize at original (4352x2448 kept whole)")
        assertNull(quality.videoTarget(CLIP_W, CLIP_H), "the clip is not scaled at original")
    }

    @Test
    fun `AC1 a tap off sends the standard size for that send and the next capture starts on again`() {
        config(true)
        launch().refresh()

        val first = reviewState()
        first.toggleHd()
        val quality = send(first)

        assertEquals(CaptureQuality.Standard, quality, "the quality after a tap off")
        assertEquals(2, photoSample(quality), "the photo's inSampleSize at the standard size (2176x1224)")
        assertEquals(VideoSize(1280, 720), quality.videoTarget(CLIP_W, CLIP_H), "the clip at the standard size")
        assertEquals(true, MsgrSettingsStore(prefs).mediaHdDefault(), "a tap never changes the stored default")
        assertEquals(true, reviewState().hd, "the next capture's HD at its start")
    }

    @Test
    fun `AC1 config off starts HD off and sends the standard size`() {
        config(false)
        launch().refresh()

        val state = reviewState()

        assertEquals(false, state.hd, "HD at the start with hdDefault false")
        assertEquals(CaptureQuality.Standard, send(state), "the quality at the start with hdDefault false")
    }

    @Test
    fun `AC1 a failing config with no cache starts HD off`() {
        launch().refresh()

        assertEquals(false, reviewState().hd, "HD at the start with the fetch failing and nothing cached")
        assertNull(MsgrSettingsStore(prefs).mediaHdDefault(), "nothing was stored by a failing fetch")
        assertEquals(1, requests.size, "one GET /config per launch")
    }

    @Test
    fun `AC2 a successful launch fetch of true is stored in the local settings`() {
        config(true)

        assertEquals(true, launch().refresh(), "the launch fetch's answer")

        assertEquals(mapOf<String, Any?>("media.hdDefault" to true), prefs.values, "the stored settings")
        assertEquals(true, MsgrSettingsStore(prefs).mediaHdDefault(), "the value read back through a rebuilt store")
    }

    @Test
    fun `AC2 a later launch whose fetch fails starts HD on from the cached value`() {
        config(true)
        launch().refresh()
        reply = { throw IOException("offline") }

        val answer = launch().refresh()

        assertEquals(true, answer, "the failing launch's answer")
        assertEquals(true, MsgrSettingsStore(prefs).mediaHdDefault(), "the stored value after the failing launch")
        assertEquals(true, reviewState().hd, "HD at the start after the failing launch")
    }

    @Test
    fun `AC2 each failure boundary keeps the cached true`() {
        config(true)
        launch().refresh()
        val failures =
            mapOf(
                "unauthorized" to { answer(401, "{}") },
                "server error" to { answer(503, """{"media":{"hdDefault":false}}""") },
                "not json" to { answer(200, "<html>") },
                "no media block" to { answer(200, "{}") },
                "hdDefault as a string" to { answer(200, """{"media":{"hdDefault":"false"}}""") },
            )
        failures.forEach { (name, arrange) ->
            arrange()

            assertEquals(true, launch().refresh(), "launch answer under: $name")
            assertEquals(true, reviewState().hd, "HD at the start under: $name")
        }
    }

    @Test
    fun `AC2 a later successful false replaces the cached true`() {
        config(true)
        launch().refresh()
        config(false)

        launch().refresh()

        assertEquals(false, MsgrSettingsStore(prefs).mediaHdDefault(), "the stored value after a fetch of false")
        assertEquals(false, reviewState().hd, "HD at the start after a fetch of false")
    }

    private companion object {
        const val PHOTO_W = 4352
        const val PHOTO_H = 2448
        const val CLIP_W = 1920
        const val CLIP_H = 1080
    }
}
