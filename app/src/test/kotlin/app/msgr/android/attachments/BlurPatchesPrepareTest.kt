// Image sizes, rectangles and timeouts are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android.attachments

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.msgr.core.camera.NormRect
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * MSGR-11.278-ANDROID nit 2 on the host: a preview prepare that was SUPERSEDED (a newer prepare or the release took
 * over) or CANCELLED stops cutting and stores nothing, where it used to keep blurring every remaining rect and could
 * put back a patch the newer prepare had dropped. The interleavings are pinned through [BlurPatches]'s `onCut` seam
 * with bounded latches (a bug fails by timeout, never hangs): the hook holds the first cut open while the other
 * side runs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class BlurPatchesPrepareTest {
    private val x = NormRect(0.1f, 0.1f, 0.3f, 0.3f)
    private val y = NormRect(0.4f, 0.1f, 0.6f, 0.3f)
    private val z = NormRect(0.7f, 0.1f, 0.9f, 0.3f)

    private fun photo(): Bitmap {
        val pixels = IntArray(80 * 60) { Color.rgb(it % 251, it % 241, it % 239) }
        return Bitmap.createBitmap(pixels, 80, 60, Bitmap.Config.ARGB_8888)
    }

    private fun CountDownLatch.awaitBounded() = assertTrue("the latch opened in time", await(WAIT_S, TimeUnit.SECONDS))

    @Test
    fun `a superseded prepare never stores a rect the newer prepare dropped`() {
        val source = photo()
        val inCut = CountDownLatch(1)
        val newerDone = CountDownLatch(1)
        val patches =
            BlurPatches(cutOnDraw = false, onCut = {
                inCut.countDown()
                newerDone.awaitBounded()
            })
        val older = thread { runBlocking { patches.prepare(source, listOf(x)) } }
        inCut.awaitBounded()

        runBlocking { patches.prepare(source, emptyList()) }
        newerDone.countDown()
        older.join(WAIT_S * 1000)

        assertEquals("the older prepare stored nothing after the newer one", 0, patches.size)
        assertNull("the dropped rect is not cached", patches.patch(source, x))
    }

    @Test
    fun `a superseded prepare cuts no further rect`() {
        val source = photo()
        val inCut = CountDownLatch(1)
        val newerDone = CountDownLatch(1)
        val cuts = AtomicInteger()
        val patches =
            BlurPatches(cutOnDraw = false, onCut = {
                if (cuts.incrementAndGet() == 1) {
                    inCut.countDown()
                    newerDone.awaitBounded()
                }
            })
        val older = thread { runBlocking { patches.prepare(source, listOf(x, y, z)) } }
        inCut.awaitBounded()

        runBlocking { patches.prepare(source, emptyList()) }
        newerDone.countDown()
        older.join(WAIT_S * 1000)

        assertEquals("rects cut by the superseded prepare", 1, cuts.get())
        assertEquals("nothing held", 0, patches.size)
    }

    @Test
    fun `a cancelled prepare cuts no further rect and stores none`() {
        val source = photo()
        val cuts = AtomicInteger()
        lateinit var job: Job
        val patches =
            BlurPatches(cutOnDraw = false, onCut = {
                cuts.incrementAndGet()
                job.cancel()
            })
        runBlocking {
            job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) { patches.prepare(source, listOf(x, y, z)) }
            job.start()
            job.join()
        }

        assertEquals("rects cut after the cancel", 1, cuts.get())
        assertEquals("patches stored by a cancelled prepare", 0, patches.size)
    }

    @Test
    fun `a prepare still cutting when the preview is released stores nothing`() {
        val source = photo()
        val inCut = CountDownLatch(1)
        val released = CountDownLatch(1)
        val patches =
            BlurPatches(cutOnDraw = false, onCut = {
                inCut.countDown()
                released.awaitBounded()
            })
        val preparing = thread { runBlocking { patches.prepare(source, listOf(x)) } }
        inCut.awaitBounded()

        patches.release()
        released.countDown()
        preparing.join(WAIT_S * 1000)

        assertEquals("patches left behind by a prepare that outlived release", 0, patches.size)
    }

    @Test
    fun `an uninterrupted prepare still cuts and stores every rect once`() {
        val source = photo()
        val cuts = AtomicInteger()
        val patches = BlurPatches(cutOnDraw = false, onCut = { cuts.incrementAndGet() })

        runBlocking { patches.prepare(source, listOf(x, y, z)) }
        runBlocking { patches.prepare(source, listOf(x, y, z)) }

        assertEquals("cuts for two identical prepares", 3, cuts.get())
        assertEquals("patches held", 3, patches.size)
    }

    @Test
    fun `without keep a drawn area is recycled at once and nothing is cached`() {
        val source = photo()
        val out = Canvas(Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888))
        val cut = AtomicInteger()
        val patches = BlurPatches(keep = false, onCut = { cut.incrementAndGet() })

        patches.drawArea(out, Paint(), source, x)
        patches.drawArea(out, Paint(), source, x)

        assertEquals("every draw cuts again", 2, cut.get())
        assertEquals("nothing cached", 0, patches.size)
    }

    private companion object {
        const val WAIT_S = 10L
    }
}
