package app.msgr.android.ui.camera

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import app.msgr.core.camera.QrPayload
import app.msgr.core.devices.LinkResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.signal.libsignal.protocol.ecc.ECKeyPair
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-31.13-ANDROID: the camera's QR state on the JVM, over [CameraQrLookups] answered by recorders. A read code shows
 * its chip (the same code read again changes nothing; any other text asks nothing of anyone); a username chip takes
 * its LOCAL name, or none once the name budget passes, and a group chip none ("Join group"); a tap opens the
 * matching sheet — a desktop link's confirm sheet sends NOTHING until confirmed, then exactly one link
 * (AC2 at the app layer) — and a flip clears the chip.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CameraQrTest {
    private lateinit var context: Context
    private val calls = CopyOnWriteArrayList<String>()
    private val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ECKeyPair.generate().publicKey.serialize())
    private val linkCode = "msgr://link?address=abc123&key=$key"

    @Before
    fun answerLookups() {
        context = RuntimeEnvironment.getApplication()
        CameraQrLookups.contactName = { _, name -> "Mara Okafor".also { calls += "contactName $name" } }
        CameraQrLookups.openUsername = { _, name ->
            calls += "openUsername $name"
            "mara".takeIf { name == "mara.42" }
        }
        CameraQrLookups.link = { _, _, name ->
            calls += "link $name"
            LinkResult.Linked
        }
    }

    @After
    fun restore() = CameraQrLookups.reset()

    /** The chip's linger timer, driven by hand (MSGR-11.222-ANDROID): it records each wait and runs out on [expire]. */
    private val linger = LingerTimer()

    /**
     * Runs [block] with a [CameraQr] on this coroutine's scope; [settle] waits for what it launched. The linger runs on
     * its own detached job (so [settle] never waits on a timer that has not run out) over [linger].
     */
    private fun withQr(block: suspend CameraQr.(settle: suspend () -> Unit) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext)
        val timers = Job()
        linger.timers = timers
        val qr = CameraQr(context, scope, BASE, CoroutineScope(coroutineContext + timers), linger::wait)
        try {
            qr.block { currentCoroutineContext().job.children.forEach { it.join() } }
        } finally {
            timers.cancel()
        }
    }

    @Test
    fun `a link code's chip shows at once, asks nobody, and the same code again changes nothing`() = withQr { settle ->
        onDecoded(linkCode)
        val first = chip

        assertTrue("chip ${first?.payload}", first?.payload is QrPayload.DesktopLink)
        onDecoded(linkCode)
        settle()
        assertSame("the chip after the same code again", first, chip)
        assertEquals("lookups", emptyList<String>(), calls.toList())
    }

    @Test
    fun `a username chip takes its local name, and a group chip none - it reads Join group`() = withQr { settle ->
        onDecoded("$BASE/u/mara.42")
        settle()
        assertEquals("username chip name", "Mara Okafor", chip?.name)

        // Production's group-name seam: an invite carries only a link id, so nothing names the group.
        onDecoded("$BASE/g/tenants1")
        settle()
        assertTrue("chip ${chip?.payload}", chip?.payload is QrPayload.GroupInvite)
        assertNull("group chip name", chip?.name)
        assertEquals("lookups", listOf("contactName mara.42"), calls.toList())
    }

    @Test
    fun `a name that does not arrive within the budget leaves the fallback label`() = withQr { settle ->
        CameraQrLookups.contactName = { _, _ -> awaitCancellation() }

        onDecoded("$BASE/u/mara.42")
        settle()

        assertTrue("chip ${chip?.payload}", chip?.payload is QrPayload.UsernameLink)
        assertNull("name after the budget", chip?.name)
    }

    @Test
    fun `any other text is a chip that asks nothing and whose tap opens nothing`() = withQr { settle ->
        onDecoded("https://example.com/x")
        tap(onOpenContact = { calls += "open $it" }, onNotFound = { calls += "notFound" })
        settle()

        assertEquals("text", "https://example.com/x", (chip?.payload as? QrPayload.Other)?.text)
        assertNull("sheet", sheet)
        assertEquals("calls", emptyList<String>(), calls.toList())
    }

    @Test
    fun `a desktop link's tap opens the confirm sheet with zero link calls, and confirm links exactly once`() = withQr {
        onDecoded(linkCode)
        tap(onOpenContact = {}, onNotFound = {})

        val link = sheet as? CameraQrSheet.Link ?: error("sheet $sheet")
        assertEquals("calls before Link this device", emptyList<String>(), calls.toList())
        assertEquals("the confirmed link", LinkResult.Linked, link.confirmation.confirm("New device"))
        assertEquals("calls after Link this device", listOf("link New device"), calls.toList())
    }

    @Test
    fun `taps open the group and safety sheets, or the username's contact (or not found)`() = withQr { settle ->
        onDecoded("$BASE/g/tenants1")
        settle()
        tap({}, {})
        val group = sheet as? CameraQrSheet.Group ?: error("sheet $sheet")
        assertEquals("group sheet link", "tenants1", group.linkId)
        assertNull("group sheet name", group.name)
        closeSheet()

        onDecoded(SAFETY_CODE)
        tap({}, {})
        assertEquals("safety sheet", SAFETY_CODE, (sheet as? CameraQrSheet.Safety)?.payload)
        closeSheet()

        val opened = CopyOnWriteArrayList<String>()
        onDecoded("$BASE/u/mara.42")
        settle()
        tap(onOpenContact = { opened += it }, onNotFound = { opened += "not found" })
        settle()
        onDecoded("$BASE/u/nobody.07")
        settle()
        tap(onOpenContact = { opened += it }, onNotFound = { opened += "not found" })
        settle()
        assertEquals("username taps", listOf("mara", "not found"), opened.toList())
        assertNull("a username tap opened a sheet", sheet)
    }

    @Test
    fun `a username tap shows the lookup on the chip until the relay answers`() = withQr { settle ->
        val answer = CompletableDeferred<String?>()
        CameraQrLookups.openUsername = { _, _ -> answer.await() }
        onDecoded("$BASE/u/mara.42")
        settle()
        val named = chip

        tap(onOpenContact = { calls += "open $it" }, onNotFound = {})
        assertTrue("looking while the relay runs", chip?.looking == true)
        assertEquals("name kept while looking", "Mara Okafor", chip?.name)
        tap(onOpenContact = { calls += "open again $it" }, onNotFound = {})
        answer.complete("mara")
        settle()

        assertSame("the chip after the answer", named, chip)
        assertEquals("opens", listOf("contactName mara.42", "open mara"), calls.toList())
    }

    @Test
    fun `a username opens only the account the named contact is, or any account when none was named`() {
        assertTrue("no local contact", usernameOpens(null, "aci-b"))
        assertTrue("the named contact", usernameOpens("aci-a", "aci-a"))
        assertFalse("moved to another account", usernameOpens("aci-a", "aci-b"))
    }

    @Test
    fun `frames are decoded at most every 100 ms, and not for 500 ms after a code was found`() {
        val pace = QrAnalysisPace()
        assertTrue("first frame", pace.due(0))
        pace.decoded(10, found = false)
        assertFalse("109 ms", pace.due(109))
        assertTrue("110 ms", pace.due(110))
        pace.decoded(120, found = true)
        assertFalse("619 ms", pace.due(619))
        assertTrue("620 ms", pace.due(620))
    }

    @Test
    fun `a flip clears the chip, and the same code then shows it again`() = withQr { settle ->
        onDecoded(linkCode)
        clear()
        assertNull("chip after clear", chip)

        onDecoded(linkCode)
        settle()
        assertTrue("chip after the code again", chip?.payload is QrPayload.DesktopLink)
    }

    @Test
    fun `another code's text reaches chip and clipboard with bidi and control characters neutralised`() = withQr {
        // RIGHT-TO-LEFT OVERRIDE and BELL, built from their code points (no invisible character in this source).
        onDecoded("https://bank.example${Char(0x202E)}lmth.exe${Char(0x07)}")
        copy()

        val shown = (chip?.payload as? QrPayload.Other)?.text
        val r = Char(0xFFFD)
        assertEquals("chip text", "https://bank.example${r}lmth.exe$r", shown)
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals("copied text", shown, clip?.getItemAt(0)?.text?.toString())
        val extras = clip?.description?.extras
        assertEquals("sensitive", true, extras?.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    @Test
    fun `clean text is copied exactly as read, line breaks included`() = withQr {
        onDecoded("WIFI:S:home;\nP:pass;;")
        copy()

        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals("copied text", "WIFI:S:home;\nP:pass;;", clip?.getItemAt(0)?.text?.toString())
    }

    // MSGR-11.222-ANDROID: the analysis reports codes only, so a chip whose code left the frame used to stay forever.
    @Test
    fun `the chip goes once its code is not read for the linger, and the same code then shows it again`() = withQr {
        onDecoded(linkCode)
        yield()
        assertEquals("linger asked for", listOf(CameraQr.CHIP_LINGER_MS), linger.asked.toList())
        assertEquals("waits running", 1, linger.running())
        assertTrue("chip before the linger ran out", chip?.payload is QrPayload.DesktopLink)

        linger.expire()

        assertNull("chip after the linger ran out with no read", chip)
        onDecoded(linkCode)
        assertTrue("the same code after expiry shows again", chip?.payload is QrPayload.DesktopLink)
    }

    @Test
    fun `each read of the same code restarts the linger, so a steady code's chip never goes`() = withQr {
        onDecoded(linkCode)
        yield()
        val first = chip
        repeat(3) {
            onDecoded(linkCode)
            yield()
        }

        assertEquals("waits started, one per read", 4, linger.asked.size)
        assertEquals("waits still running (each read restarted the one before)", 1, linger.running())
        assertSame("the chip across the reads", first, chip)
    }

    @Test
    fun `the linger spans several reads of a steady code, and a flip still clears at once`() = withQr {
        val steadyRead = QrAnalysisPace.AFTER_FOUND_MS + QrAnalysisPace.EVERY_MS
        val lingerMs = CameraQr.CHIP_LINGER_MS
        assertTrue("linger $lingerMs ms vs a read every ~$steadyRead ms", lingerMs >= 3 * steadyRead)

        onDecoded(linkCode)
        yield()
        clear()

        assertNull("chip right after a flip, before any linger ran out", chip)
        yield()
        assertEquals("waits still running after the flip", 0, linger.running())
    }

    @Test
    fun `a username lookup in flight keeps its chip past the linger, which then clears it`() = withQr { settle ->
        val answer = CompletableDeferred<String?>()
        CameraQrLookups.openUsername = { _, _ -> answer.await() }
        onDecoded("$BASE/u/mara.42")
        settle()
        tap(onOpenContact = {}, onNotFound = {})

        linger.release()
        yield()
        assertTrue("looking after the linger ran out mid-lookup", chip?.looking == true)
        answer.complete("mara")
        settle()
        linger.settle()

        assertNull("chip once the lookup ended", chip)
    }

    /** A linger timer under the test's control: [wait] suspends until [release] (or [expire], which also waits). */
    private class LingerTimer {
        val asked = CopyOnWriteArrayList<Long>()
        lateinit var timers: Job
        private val gates = CopyOnWriteArrayList<CompletableDeferred<Unit>>()

        suspend fun wait(ms: Long) {
            asked += ms
            val gate = CompletableDeferred<Unit>()
            gates += gate
            try {
                gate.await()
            } finally {
                gates -= gate
            }
        }

        /** How many waits are still running (not restarted, not cancelled, not run out). */
        fun running(): Int = gates.size

        /** The running wait runs out. */
        fun release() = gates.forEach { it.complete(Unit) }

        /** Waits for the timers' coroutines to finish. */
        suspend fun settle() = timers.children.forEach { it.join() }

        /** The running wait runs out, and its expiry has run. */
        suspend fun expire() {
            release()
            settle()
        }
    }

    private companion object {
        const val BASE = "https://msgr.example"

        // "CAI" + filler: Base64 of 0x08 0x02 ... — the scannable fingerprint's version-2 prefix.
        const val SAFETY_CODE = "CAISIGZpbmdlcnByaW50"
    }
}
