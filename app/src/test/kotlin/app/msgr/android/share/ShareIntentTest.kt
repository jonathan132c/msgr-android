package app.msgr.android.share

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.core.content.pm.ShortcutManagerCompat
import app.msgr.android.MainActivity
import app.msgr.android.R
import app.msgr.android.notify.MessageNotifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/**
 * MSGR-28.3-ANDROID: the real [Intent] path into [PendingShare.offer] — what MainActivity hands it — and the
 * production manifest's ACTION_SEND filters as the package manager resolves them (red before the filters existed):
 * text/plain and image types reach MainActivity; ACTION_SEND_MULTIPLE and other types reach nothing in msgr. A plain
 * Application keeps MsgrApp's network and database out of this JVM test; the manifest is the merged debug one.
 * MSGR-28.2-ANDROID: a direct-share tap's shortcut id reaches the same offer, MainActivity's android.app.shortcuts
 * meta-data declares the share target the published shortcuts' category names, and a published shortcut's fields hold
 * the chat's name and conversation id only. MSGR-11.205-ANDROID: an image is refused without a read grant, and also
 * WITH the flag when msgr could read the Uri on its own (a READ_CONTACTS-guarded provider, msgr's own provider, an
 * authority that does not resolve) — the providers are installed into Robolectric's package manager.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ShareIntentTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun providers() {
        install("com.android.providers.media", "media", readPermission = null)
        install("com.android.providers.contacts", "com.android.contacts", Manifest.permission.READ_CONTACTS)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
    }

    private fun install(
        packageName: String,
        authority: String,
        readPermission: String?,
    ) {
        val application = ApplicationInfo().also { it.packageName = packageName }
        val provider =
            ProviderInfo().also {
                it.packageName = packageName
                it.name = "$packageName.Provider"
                it.authority = authority
                it.readPermission = readPermission
                it.applicationInfo = application
            }
        val info =
            PackageInfo().also {
                it.packageName = packageName
                it.applicationInfo = application
                it.providers = arrayOf(provider)
            }
        shadowOf(app.packageManager).installPackage(info)
    }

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

        assertTrue("offered", PendingShare.offer(intent, app))
        val content = PendingShare.share.value?.content
        assertEquals("text", URL, (content as? PendingShare.Content.Text)?.text)
    }

    @Test
    fun `a shared image intent is offered by its content Uri`() {
        val uri = Uri.parse("content://media/external/images/media/42")
        // Real senders (ShareCompat, the system chooser) attach the read grant with the stream.
        val intent =
            Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        assertTrue("offered", PendingShare.offer(intent, app))

        assertEquals("uri", uri, (PendingShare.share.value?.content as? PendingShare.Content.Image)?.uri)
    }

    @Test
    fun `an image share without a read grant is refused`() {
        val uri = Uri.parse("content://com.android.contacts/contacts/1/photo")
        val ungranted = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)

        assertFalse("offered without FLAG_GRANT_READ_URI_PERMISSION", PendingShare.offer(ungranted, app))
        assertNull("waiting share", PendingShare.share.value)
    }

    @Test
    fun `a flagged image share of a Uri msgr reads with its own permission is refused`() {
        // A hostile sender sets the grant flag itself: the system skips its check when msgr can already read the Uri.
        val uri = Uri.parse("content://com.android.contacts/contacts/1/photo")
        val flagged =
            Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        // Refused for msgr's held permission, not for an authority that fails to resolve.
        @Suppress("DEPRECATION")
        val provider = app.packageManager.resolveContentProvider("com.android.contacts", 0)
        assertEquals("contacts provider", Manifest.permission.READ_CONTACTS, provider?.readPermission)

        assertFalse("offered a READ_CONTACTS-guarded Uri", PendingShare.offer(flagged, app))
        assertNull("waiting share", PendingShare.share.value)
    }

    @Test
    fun `a flagged image share of msgr's own provider or an unresolved authority is refused`() {
        fun flagged(uri: String) = Intent(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val offered =
            listOf(
                "content://${app.packageName}.androidx-startup/x.jpg",
                "content://com.example.unknown/x.jpg",
                "content://10@media/external/images/media/42",
            ).filter { PendingShare.offer(flagged(it), app) }

        assertTrue("offered: $offered", offered.isEmpty())
        assertNull("waiting share", PendingShare.share.value)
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
            ).filter { PendingShare.offer(it, app) }

        assertTrue("offered: $refused", refused.isEmpty())
        assertNull("waiting share", PendingShare.share.value)
    }

    @Test
    fun `a direct-share tap's shortcut id is offered as the requested conversation, a plain share requests none`() {
        val direct =
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, URL)
                .putExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID, "c-mara")

        assertTrue("direct offered", PendingShare.offer(direct, app))
        val share = checkNotNull(PendingShare.share.value)
        assertEquals("requested", "c-mara", share.requestedConversationId)
        assertNull("chosen before the shell checked it", share.conversationId)

        PendingShare.offer(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, URL), app)
        assertNull("plain share requested", PendingShare.share.value?.requestedConversationId)
    }

    @Test
    fun `a shortcut id on a refused share offers nothing`() {
        val refused =
            Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///sdcard/x.jpg"))
                .putExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID, "c-mara")

        assertFalse("offered", PendingShare.offer(refused, app))
        assertNull("waiting share", PendingShare.share.value)
    }

    @Test
    fun `MainActivity declares the share target the published shortcuts name`() {
        val context = RuntimeEnvironment.getApplication()
        val info =
            context.packageManager.getActivityInfo(
                ComponentName(context, MainActivity::class.java),
                PackageManager.GET_META_DATA,
            )
        val resource = info.metaData?.getInt("android.app.shortcuts") ?: 0
        assertEquals("android.app.shortcuts meta-data", R.xml.shortcuts, resource)

        val targets = shareTargets(context.resources.getXml(resource))
        assertEquals("share targets", listOf(MainActivity::class.java.name), targets.map { it.targetClass })
        assertEquals("mime types", setOf("text/plain", "image/*"), targets.single().mimeTypes)
        assertEquals("categories", setOf(ShareShortcuts.CATEGORY), targets.single().categories)
    }

    @Test
    fun `a published shortcut carries the chat's name and routing id only`() {
        val context = RuntimeEnvironment.getApplication()
        val target = ShareShortcuts.ShareTarget(id = "c-mara", title = "Mara Okafor", peerAci = "aci-mara")

        val shortcut = ShareShortcuts.shortcutOf(context, target, rank = 2)

        assertEquals("id", "c-mara", shortcut.id)
        assertEquals("short label", "Mara Okafor", shortcut.shortLabel.toString())
        assertEquals("rank", 2, shortcut.rank)
        assertNull("long label", shortcut.longLabel)
        assertEquals("categories", setOf(ShareShortcuts.CATEGORY), shortcut.categories)
        assertEquals("locus", "c-mara", shortcut.locusId?.id)
        val extras = shortcut.intent.extras
        assertEquals("intent extras", setOf(MessageNotifier.EXTRA_CONVERSATION_ID), extras?.keySet())
        assertEquals("intent conversation", "c-mara", extras?.getString(MessageNotifier.EXTRA_CONVERSATION_ID))
        assertEquals("intent target", MainActivity::class.java.name, shortcut.intent.component?.className)
    }

    /** One <share-target> of a shortcuts XML. */
    private data class ShareTargetXml(
        val targetClass: String?,
        val mimeTypes: Set<String>,
        val categories: Set<String>,
    )

    private fun shareTargets(parser: XmlPullParser): List<ShareTargetXml> {
        val targets = mutableListOf<ShareTargetXml>()
        var targetClass: String? = null
        val mimeTypes = mutableSetOf<String>()
        val categories = mutableSetOf<String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            val start = parser.eventType == XmlPullParser.START_TAG
            fun attribute(name: String): String = parser.getAttributeValue(ANDROID_NS, name)
            when {
                start && parser.name == "share-target" -> targetClass = attribute("targetClass")
                start && parser.name == "data" -> mimeTypes += attribute("mimeType")
                start && parser.name == "category" -> categories += attribute("name")
                parser.eventType == XmlPullParser.END_TAG && parser.name == "share-target" -> {
                    targets += ShareTargetXml(targetClass, mimeTypes.toSet(), categories.toSet())
                    mimeTypes.clear()
                    categories.clear()
                }
            }
        }
        return targets
    }

    private companion object {
        const val URL = "https://example.test/x"
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
