package app.msgr.android.share

import android.app.Application
import android.content.Intent
import android.net.Uri
import app.msgr.android.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * MSGR-28.3-ANDROID: the real [Intent] path into [PendingShare.offer] — what MainActivity hands it — and the
 * production manifest's ACTION_SEND filters as the package manager resolves them (red before the filters existed):
 * text/plain and image types reach MainActivity; ACTION_SEND_MULTIPLE and other types reach nothing in msgr. A plain
 * Application keeps MsgrApp's network and database out of this JVM test; the manifest is the merged debug one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ShareIntentTest {
    @After
    fun clear() {
        PendingShare.share.value?.let(PendingShare::consume)
    }

    @Test
    fun `the manifest offers msgr for shared text and images only`() {
        val context = RuntimeEnvironment.getApplication()
        fun resolves(intent: Intent): Boolean = context.packageManager
            .queryIntentActivities(intent.setPackage(context.packageName), 0)
            .any { it.activityInfo.name == MainActivity::class.java.name }

        assertTrue("text/plain", resolves(Intent(Intent.ACTION_SEND).setType("text/plain")))
        assertTrue("image/jpeg", resolves(Intent(Intent.ACTION_SEND).setType("image/jpeg")))
        assertTrue("image/gif", resolves(Intent(Intent.ACTION_SEND).setType("image/gif")))
        assertFalse("send multiple", resolves(Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg")))
        assertFalse("video", resolves(Intent(Intent.ACTION_SEND).setType("video/mp4")))
    }

    @Test
    fun `a shared text intent is offered with its text unchanged`() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, URL)

        assertTrue("offered", PendingShare.offer(intent))
        val content = PendingShare.share.value?.content
        assertEquals("text", URL, (content as? PendingShare.Content.Text)?.text)
    }

    @Test
    fun `a shared image intent is offered by its content Uri`() {
        val uri = Uri.parse("content://media/external/images/media/42")
        val intent = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)

        assertTrue("offered", PendingShare.offer(intent))

        assertEquals("uri", uri, (PendingShare.share.value?.content as? PendingShare.Content.Image)?.uri)
    }

    @Test
    fun `a file Uri, a missing extra or another action is never offered`() {
        val file = Uri.parse("file:///sdcard/x.jpg")
        val refused =
            listOf(
                Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, file),
                Intent(Intent.ACTION_SEND).setType("image/jpeg"),
                Intent(Intent.ACTION_SEND).setType("text/plain"),
                Intent(Intent.ACTION_VIEW).setType("text/plain").putExtra(Intent.EXTRA_TEXT, URL),
                Intent(Intent.ACTION_SEND_MULTIPLE).setType("text/plain").putExtra(Intent.EXTRA_TEXT, URL),
            ).filter(PendingShare::offer)

        assertTrue("offered: $refused", refused.isEmpty())
        assertNull("waiting share", PendingShare.share.value)
    }

    private companion object {
        const val URL = "https://example.test/x"
    }
}
