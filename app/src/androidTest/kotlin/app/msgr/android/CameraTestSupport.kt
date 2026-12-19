package app.msgr.android

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityCompat
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.ui.camera.CameraPermission
import app.msgr.android.ui.camera.CameraSession
import app.msgr.android.ui.camera.CameraSessions
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.MicPermission
import app.msgr.android.ui.camera.QrAnalysisPace
import app.msgr.android.ui.camera.QrFrameDecoder
import app.msgr.android.ui.camera.ScreenFlashLight
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.camera.FlashMode
import app.msgr.core.camera.Lens
import app.msgr.core.camera.ScreenFlash
import app.msgr.core.camera.ZoomRange
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.rules.ExternalResource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

// MSGR-31.3-ANDROID: the camera's instrumented suites run over a fake CameraSession — no real camera decides an
// outcome — installed through CameraSessions.factory, with CAMERA granted or refused through CameraPermission.check.

/**
 * A camera that binds at once with a scripted [zoom] range and "takes" [photo]; every call is recorded. Like the real
 * session, a front-lens photo that [ScreenFlash.fires] for (with the scripted [lowLight] reading) is taken under the
 * screen's light: [screenLight] records "on" when on() returns (a white frame drawn), "capture", then "off".
 */
class FakeCameraSession(
    private val zoom: ZoomRange = ZoomRange(0.5f, 8f),
    private val photo: ByteArray = fixtureJpeg(),
    private val failCapture: Boolean = false,
    private val lowLight: Boolean = false,
) : CameraSession {
    val binds: MutableList<Lens> = CopyOnWriteArrayList()
    val zooms: MutableList<Float> = CopyOnWriteArrayList()
    val focuses: MutableList<Boolean> = CopyOnWriteArrayList()
    val flashes: MutableList<FlashMode> = CopyOnWriteArrayList()
    val screenLight: MutableList<String> = CopyOnWriteArrayList()

    override fun previewView(): View? = null

    override fun bind(
        owner: LifecycleOwner,
        lens: Lens,
        onBound: (ZoomRange) -> Unit,
        onFailed: () -> Unit,
    ) {
        binds += lens
        bound = true
        onBound(zoom)
    }

    override fun setZoomRatio(ratio: Float) {
        zooms += ratio
    }

    override fun focus(
        x: Float,
        y: Float,
        lock: Boolean,
    ) {
        focuses += lock
    }

    override suspend fun takePhoto(
        flash: FlashMode,
        screen: ScreenFlashLight,
    ): ByteArray {
        flashes += flash
        val lit = ScreenFlash.fires(binds.last(), flash, lowLight)
        try {
            if (lit) {
                screen.on()
                screenLight += "on"
            }
            if (failCapture) throw IOException("fake capture failure")
            if (lit) screenLight += "capture"
            return photo
        } finally {
            if (lit) {
                screen.off()
                screenLight += "off"
            }
        }
    }

    /** MSGR-31.5-ANDROID: each recording's audio flag, torch flag, and each finalized file (holding [fakeVideoClip]). */
    val recordings: MutableList<Boolean> = CopyOnWriteArrayList()
    val torches: MutableList<Boolean> = CopyOnWriteArrayList()
    val finalized: MutableList<File> = CopyOnWriteArrayList()
    private var active: Pair<File, (Boolean) -> Unit>? = null

    override fun startRecording(
        output: File,
        audio: Boolean,
        torch: Boolean,
        onFinalized: (Boolean) -> Unit,
    ) {
        recordings += audio
        torches += torch
        active = output to onFinalized
    }

    /** Like the Recorder: the file is written, then its Finalize arrives later on the main thread. */
    override fun stopRecording() {
        val (file, done) = active ?: return
        active = null
        file.writeBytes(fakeVideoClip)
        finalized += file
        Handler(Looper.getMainLooper()).post { done(true) }
    }

    /** MSGR-11.222-ANDROID: each unbind, and whether a lens is bound right now (bind sets it, unbind clears it). */
    val unbinds: MutableList<Long> = CopyOnWriteArrayList()

    @Volatile
    var bound: Boolean = false
        private set

    override fun unbind() {
        unbinds += SystemClock.uptimeMillis()
        bound = false
    }

    // MSGR-31.13-ANDROID: the fixture frame source. The listener the camera installs (null while it is not reading).
    private val qrListener = MutableStateFlow<((String) -> Unit)?>(null)

    override fun setQrListener(listener: ((String) -> Unit)?) {
        qrListener.value = listener
    }

    /**
     * Feeds the camera's analyzer one fixture QR frame showing [text]: a ZXing-encoded luminance image decoded by the
     * production [QrFrameDecoder] (the real decode, not a string hand-off), then delivered on the main thread as the
     * real session delivers it. Waits (bounded) until the camera is reading codes; returns the uptime at which the
     * frame reached the analyzer, the clock AC1's 1 s is measured on.
     *
     * MSGR-11.222-ANDROID: the code then stays in view until [hideQr], as a code held in front of the real camera does:
     * it is delivered again every [QrAnalysisPace.AFTER_FOUND_MS] to whatever listener is installed (none under a
     * sheet), so the chip's linger never runs out under a test that is still looking at it.
     */
    fun showQr(text: String): Long {
        val listener = awaitQrListener()
        val frameAt = SystemClock.uptimeMillis()
        val (luminance, edge) = qrFrame(text)
        val decoded = QrFrameDecoder().decode(luminance, edge, edge, edge)
        check(decoded == text) { "the fixture frame decoded to '$decoded', not '$text'" }
        hideQr()
        inView = decoded
        main.post { listener(decoded) }
        main.postDelayed(repeatRead, QrAnalysisPace.AFTER_FOUND_MS)
        return frameAt
    }

    /** The code leaves the frame: nothing is delivered again. */
    fun hideQr() {
        inView = null
        main.removeCallbacks(repeatRead)
    }

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var inView: String? = null

    private val repeatRead: Runnable =
        object : Runnable {
            override fun run() {
                val text = inView ?: return
                qrListener.value?.invoke(text)
                main.postDelayed(this, QrAnalysisPace.AFTER_FOUND_MS)
            }
        }

    private fun awaitQrListener(): (String) -> Unit = runBlocking {
        withTimeoutOrNull(QR_LISTENER_WAIT_MS) { qrListener.filterNotNull().first() }
    } ?: error("the camera did not start reading QR codes within $QR_LISTENER_WAIT_MS ms")

    /** Whether the camera is reading codes right now (false under a sheet the chip opened). */
    val readingQr: Boolean get() = qrListener.value != null

    private companion object {
        const val QR_LISTENER_WAIT_MS = 10_000L
        const val QR_EDGE = 360
    }

    /** [text] as a [QR_EDGE]-pixel square QR frame: one luminance byte per pixel, black 0, white 255. */
    private fun qrFrame(text: String): Pair<ByteArray, Int> {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, QR_EDGE, QR_EDGE)
        val bytes = ByteArray(QR_EDGE * QR_EDGE) { i -> if (matrix[i % QR_EDGE, i / QR_EDGE]) 0 else -1 }
        return bytes to QR_EDGE
    }
}

/** The fake recorder's clip: recognisable bytes standing in for an MP4 (the review never decodes a video). */
val fakeVideoClip: ByteArray = "msgr fake mp4 clip".toByteArray()

/** A solid [color] JPEG, [width] x [height]: the fake camera's photo, recognisable by its centre pixel. */
fun fixtureJpeg(
    color: Int = Color.RED,
    width: Int = 64,
    height: Int = 48,
): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
}

/**
 * Installs [session] as the camera and answers CAMERA as [granted] for one test, restoring both after. Refused, every
 * permission request the activity makes is recorded in [requests] and answered "deny" (a runtime grant cannot be
 * revoked in-process — revoking kills the app — the CallPermissionPromptRule pattern). Open Settings is recorded in
 * [settingsOpened] instead of leaving the app. The capture cache starts and ends empty.
 */
class FakeCameraRule(
    val session: FakeCameraSession = FakeCameraSession(),
    private val granted: Boolean = true,
    private val mic: Boolean = true,
) : ExternalResource() {
    val requests: MutableList<List<String>> = CopyOnWriteArrayList()
    val settingsOpened: MutableList<String> = CopyOnWriteArrayList()

    override fun before() {
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
        installFakeCamera(session, granted)
        // MSGR-31.5-ANDROID: RECORD_AUDIO answered by the seam; refused, the one-time ask counts as already made.
        MicPermission.check = { mic }
        MicPermission.asked = !mic
        CameraPermission.openSettings = { settingsOpened += it.packageName }
        if (!granted) ActivityCompat.setPermissionCompatDelegate(DenyingDelegate(requests))
    }

    override fun after() {
        session.hideQr()
        ActivityCompat.setPermissionCompatDelegate(null)
        CameraSessions.factory = CameraSessions.system
        CameraPermission.check = CameraPermission.system
        CameraPermission.openSettings = CameraPermission.systemSettings
        MicPermission.check = MicPermission.system
        MicPermission.asked = false
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }
}

/** The fake camera and the grant answer, also for the force-stop halves (each runs in its own process). */
fun installFakeCamera(
    session: CameraSession,
    granted: Boolean = true,
) {
    CameraSessions.factory = { session }
    CameraPermission.check = { granted }
}

private class DenyingDelegate(
    private val requests: MutableList<List<String>>,
) : ActivityCompat.PermissionCompatDelegate {
    override fun requestPermissions(
        activity: Activity,
        permissions: Array<String>,
        requestCode: Int,
    ): Boolean {
        requests += permissions.toList()
        val results = IntArray(permissions.size) { PackageManager.PERMISSION_DENIED }
        val data =
            Intent()
                .putExtra(RequestMultiplePermissions.EXTRA_PERMISSIONS, permissions)
                .putExtra(RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS, results)
        // Delivered later, as the dialog's answer is: never inside the launch that asked.
        val registry = (activity as ComponentActivity).activityResultRegistry
        Handler(Looper.getMainLooper()).post { registry.dispatchResult(requestCode, Activity.RESULT_OK, data) }
        return true
    }

    override fun onActivityResult(
        activity: Activity,
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ): Boolean = false
}

/** The camera's capture cache, cacheDir/captures. */
fun captureDir(): File = File(targetContext().cacheDir, CaptureStore.DIR)

/** The recorder's short-lived plaintext output directory, noBackupFilesDir/captures-rec (MSGR-31.5-ANDROID). */
fun recordTempDir(): File = File(targetContext().noBackupFilesDir, CaptureStore.VIDEO_TEMP_DIR)

/** The files in the capture cache right now. */
fun captureFiles(): List<File> = captureDir().listFiles().orEmpty().toList()

/** How many images MediaStore shows this app (without READ_MEDIA_IMAGES: only what this app contributed). */
fun mediaStoreImageCount(): Int = targetContext().contentResolver
    .query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID), null, null, null)
    ?.use { it.count } ?: 0

/** The control with exactly [description] (its merged node). */
fun described(description: String): SemanticsMatcher = hasContentDescription(description)

/** Waits for the chat list, taps its Camera button and waits for the camera's controls. */
fun ComposeTestRule.openCameraFromChatList() {
    awaitNode(heading("Chats"))
    val camera = hasContentDescription("Camera") and hasClickAction()
    awaitNode(camera)
    onNode(camera).performClick()
    val menuCamera = androidx.compose.ui.test.hasText("Camera") and hasClickAction()
    awaitNode(menuCamera)
    onNode(menuCamera).performClick()
    awaitNode(hasTestTag(CameraTags.SCREEN))
}

/**
 * MSGR-31.11-ANDROID: opens the Stories tab (once its tab item has appeared), taps its "New photo story" button and
 * waits for the camera's controls. One tap: there is no Camera/Photos menu to choose from. The button is awaited
 * ENABLED: while msgr.db opens, StoriesRoute draws it disabled and a tap there navigates nowhere.
 */
fun ComposeTestRule.openCameraFromStories() {
    awaitNode(tabNode("Stories"))
    onNode(tabNode("Stories")).performClick()
    awaitNode(heading("Stories"))
    val newPhoto = described("New photo story") and hasClickAction() and isEnabled()
    awaitNode(newPhoto)
    onNode(newPhoto).performClick()
    awaitNode(hasTestTag(CameraTags.SCREEN))
}

/**
 * MSGR-31.21-ANDROID: opens conversation [id] from the chat list, taps the composer's Camera and waits for the
 * camera's controls (the same camera screen the chat list's button opens).
 */
fun ComposeTestRule.openCameraFromConversation(id: String) {
    awaitNode(chatRow(id))
    onNode(chatRow(id)).performClick()
    awaitNode(hasTestTag(ConversationTags.CAMERA))
    onNode(hasTestTag(ConversationTags.CAMERA)).performClick()
    awaitNode(hasTestTag(CameraTags.SCREEN))
}

/**
 * Waits (bounded) until a node matching [matcher] exists, reading the merged semantics tree on the MAIN thread.
 * [awaitNode] reads it from the test thread, and Compose 1.8 observes that read: when it overlaps a main-thread draw,
 * as it can while a camera send navigates away, Compose throws "Detected multithreaded access to
 * SnapshotStateObserver". Used by CameraStoriesEntryTest's post-send waits. Reads only the
 * activity's own window, so use it for nodes outside dialogs and popups.
 */
fun AndroidComposeTestRule<*, out ComponentActivity>.awaitNodeOnMain(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) { existsOnMain(matcher) }
}

/** Waits (bounded) until no node matches [matcher], read on the main thread like [awaitNodeOnMain]. */
fun AndroidComposeTestRule<*, out ComponentActivity>.awaitNoNodeOnMain(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) { !existsOnMain(matcher) }
}

/** Whether a node matching [matcher] exists now, read on the main thread like [awaitNodeOnMain]; never waits. */
fun AndroidComposeTestRule<*, out ComponentActivity>.existsOnMain(matcher: SemanticsMatcher): Boolean {
    val decor = activity.window.decorView
    return runOnUiThread {
        composeRoots(decor).sumOf { root -> matching(root.semanticsOwner.rootSemanticsNode, matcher) } > 0
    }
}

private fun composeRoots(view: View): List<ViewRootForTest> = when (view) {
    is ViewRootForTest -> listOf(view)
    is ViewGroup -> (0 until view.childCount).flatMap { composeRoots(view.getChildAt(it)) }
    else -> emptyList()
}

private fun matching(
    node: SemanticsNode,
    matcher: SemanticsMatcher,
): Int {
    val live = node.layoutInfo.isAttached && !node.layoutInfo.isDeactivated
    val self = if (live && matcher.matches(node)) 1 else 0
    return self + node.children.sumOf { matching(it, matcher) }
}

/** The CAMERA permission name, for request assertions. */
const val CAMERA_PERMISSION = Manifest.permission.CAMERA
