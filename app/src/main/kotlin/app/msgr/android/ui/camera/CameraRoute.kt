package app.msgr.android.ui.camera

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Choreographer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.core.camera.CameraState
import app.msgr.core.camera.FlashMode
import app.msgr.core.camera.FocusPoint
import app.msgr.core.camera.ZoomPills
import app.msgr.core.camera.ZoomRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume

/**
 * The camera (MSGR-31.3-ANDROID), opened full screen from the chat list's Camera button. Always FLAG_SECURE. Asks for
 * CAMERA the first time with a one-line rationale; refused, it shows the in-screen message with Open Settings and binds
 * no preview. The grant is re-read on every resume. Flash and grid come from, and go to, the device's msgr.settings.
 * A photo (or a photo picked through the system Photo Picker, no storage permission) is written only to the encrypted
 * capture cache and handed to [onCaptured] with its id; nothing reaches MediaStore. [lifecycleOwner] is the nav entry
 * the camera binds to.
 */
@Composable
fun CameraRoute(
    lifecycleOwner: LifecycleOwner,
    onClose: () -> Unit,
    onCaptured: (String) -> Unit,
) {
    SecureWindow()
    CameraStatusBarIcons()
    val context = LocalContext.current.applicationContext
    // The stored flash and grid are read before the first frame of controls, off the main thread (Keystore IPC).
    val start by produceState<CameraState?>(null, context) { value = storedCameraState(context) }
    val opening = start
    if (opening == null) {
        Box(Modifier.fillMaxSize().background(CameraDimens.background))
        return
    }
    CameraContent(opening, lifecycleOwner, onClose, onCaptured)
}

@Composable
private fun CameraContent(
    opening: CameraState,
    owner: LifecycleOwner,
    onClose: () -> Unit,
    onCaptured: (String) -> Unit,
) {
    // The preview view is built on the activity's context (display rotation); files and settings use the app's.
    val activity = LocalContext.current
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val captured by rememberUpdatedState(onCaptured)
    val camera =
        remember(activity) {
            val session = CameraSessions.factory(activity)
            val capture = Capture(scope, CaptureStore(context), session, onCaptured = { id -> captured(id) })
            CameraController(opening, context, session, capture) { close() }
        }
    val ask = rememberLauncherForActivityResult(RequestCameraPermission()) { camera.onPermission(it) }
    LaunchedEffect(Unit) { if (camera.access != CameraAccess.Granted) ask.launch(Unit) }
    RegrantOnResume(owner, context) { camera.onPermission(true) }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) camera.onPicked(uri)
        }
    camera.pickPhoto = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    // No preview is bound while access is refused; a lens change rebinds.
    val granted = camera.access == CameraAccess.Granted
    val lens = camera.state.lens
    DisposableEffect(granted, lens, owner) {
        if (granted) camera.bind(owner)
        onDispose { if (granted) camera.unbind() }
    }
    val view = camera.previewView
    CameraScreen(
        ui = camera.ui(),
        actions = camera,
        preview = { if (view != null) AndroidView({ view }, Modifier.fillMaxSize()) },
    )
}

/**
 * The camera screen's state and actions over one [session]: the camera state, the permission, the bound zoom range, a
 * problem to show, and the capture in flight. Flash and grid changes are persisted to msgr.settings as they happen.
 */
// detekt TooManyFunctions: it IS the screen's CameraActions (ten callbacks) plus the route's four hooks.
@Suppress("TooManyFunctions")
private class CameraController(
    opening: CameraState,
    private val context: Context,
    private val session: CameraSession,
    private val capture: Capture,
    private val close: () -> Unit,
) : CameraActions {
    var state by mutableStateOf(opening)
        private set
    var access by mutableStateOf(if (CameraPermission.check(context)) CameraAccess.Granted else CameraAccess.Asking)
        private set
    private var range by mutableStateOf<ZoomRange?>(null)
    private var notice by mutableStateOf<CameraNotice?>(null)
    private var capturing by mutableStateOf(false)
    private var screenFlash by mutableStateOf(false)

    // Completed by the overlay's draw pass once a white frame has been drawn since the last on().
    private var flashDrawn: CompletableDeferred<Unit>? = null

    /** The white screen the session lights the front lens with; on() returns once a white frame has been shown. */
    private val light =
        object : ScreenFlashLight {
            override suspend fun on() {
                val drawn = CompletableDeferred<Unit>()
                flashDrawn = drawn
                screenFlash = true
                drawn.await()
                // Drawn during this frame; when the next frame starts, that one has been handed to the display.
                awaitNextFrame()
            }

            override fun off() {
                flashDrawn = null
                screenFlash = false
            }
        }

    /** The Photo Picker launch, set by the route once its launcher exists. */
    var pickPhoto: () -> Unit = {}

    val previewView get() = session.previewView()

    fun ui(): CameraUi = CameraUi(
        state = state,
        zoomStops = range?.let(ZoomPills::of).orEmpty(),
        access = access,
        notice = notice,
        capturing = capturing,
        screenFlash = screenFlash,
    )

    fun onPermission(granted: Boolean) {
        access = if (granted) CameraAccess.Granted else CameraAccess.Denied
    }

    fun bind(owner: LifecycleOwner) {
        notice = null
        session.bind(
            owner,
            state.lens,
            onBound = { bound ->
                range = bound
                session.setZoomRatio(bound.clamp(state.zoomRatio))
            },
            onFailed = { notice = CameraNotice.BindFailed },
        )
    }

    fun unbind() = session.unbind()

    fun onPicked(uri: Uri) = capture.picked(context, uri) { notice = it }

    override fun onClose() = close()

    override fun onCycleFlash() {
        state = state.cycleFlash()
        val key = state.flash.key
        persist(context) { it.setCameraFlash(key) }
    }

    override fun onToggleGrid() {
        state = state.toggleGrid()
        val on = state.grid
        persist(context) { it.setCameraGrid(on) }
    }

    override fun onZoom(ratio: Float) {
        val bound = range ?: return
        state = state.zoomTo(ratio, bound)
        session.setZoomRatio(state.zoomRatio)
    }

    override fun onPickPhoto() = pickPhoto()

    override fun onShutter() {
        if (capturing || access != CameraAccess.Granted) return
        capturing = true
        notice = null
        // The session decides whether the front lens's white screen is needed (On, or Auto in metered low light).
        capture.photo(state, light) { failure ->
            notice = failure
            capturing = false
        }
    }

    override fun onScreenFlashDrawn() {
        flashDrawn?.complete(Unit)
    }

    override fun onFlip() {
        range = null
        state = state.flip()
    }

    override fun onFocus(
        point: FocusPoint,
        lock: Boolean,
    ) = session.focus(point.x, point.y, lock)

    override fun onOpenSettings() = CameraPermission.openSettings(context)
}

/** Sets the grant again on every resume of [owner] once the system reports it (allowed in Settings, then back). */
@Composable
private fun RegrantOnResume(
    owner: LifecycleOwner,
    context: Context,
    onGranted: () -> Unit,
) {
    val granted by rememberUpdatedState(onGranted)
    DisposableEffect(owner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME && CameraPermission.check(context)) granted()
            }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/**
 * One photo or picked image into the encrypted capture cache, then [onCaptured] with its id. A failure (or the screen
 * leaving mid-capture) deletes the partial file; a failure is reported, never a silent no-op.
 */
private class Capture(
    private val scope: CoroutineScope,
    private val store: CaptureStore,
    private val session: CameraSession,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onCaptured: (String) -> Unit,
) {
    fun photo(
        state: CameraState,
        light: ScreenFlashLight,
        onDone: (CameraNotice?) -> Unit,
    ) = write(onDone) { id ->
        // The photo arrives in memory and is only ever written encrypted.
        val jpeg = session.takePhoto(state.flash, light)
        withContext(io) { store.open(id).use { it.write(jpeg) } }
    }

    fun picked(
        context: Context,
        uri: Uri,
        onFailed: (CameraNotice) -> Unit,
    ) = write({ failure -> if (failure != null) onFailed(failure) }) { id ->
        withContext(io) {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("no stream for the pick")
            input.use { store.copyIn(id, it) }
        }
    }

    private fun write(
        onDone: (CameraNotice?) -> Unit,
        into: suspend (String) -> Unit,
    ) {
        val id = store.newId()
        // Main.immediate: the review is opened from here, and NavController must only be touched on the main
        // thread (off it, the new entry never leaves INITIALIZED and the activity's teardown crashes) —
        // NewConversation's rule.
        scope.launch(Dispatchers.Main.immediate) {
            try {
                into(id)
                onDone(null)
                onCaptured(id)
            } catch (e: CancellationException) {
                store.delete(id)
                throw e
            } catch (
                // detekt TooGenericExceptionCaught: CameraX (ImageCaptureException), the Keystore, the provider and
                // I/O failures all end the same way: the partial capture deleted and "could not be taken" shown.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                MsgrLogger.error(LOG_TAG, "capture_failed", e)
                withContext(io) { store.delete(id) }
                onDone(CameraNotice.CaptureFailed)
            }
        }
    }
}

/** Returns when the main thread's next frame starts (call on the main thread). */
private suspend fun awaitNextFrame() = suspendCancellableCoroutine { next ->
    val choreographer = Choreographer.getInstance()
    val callback = Choreographer.FrameCallback { if (next.isActive) next.resume(Unit) }
    choreographer.postFrameCallback(callback)
    next.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
}

/** The opening state with the device's stored flash and grid; defaults when msgr.settings cannot be opened. */
private suspend fun storedCameraState(
    context: Context,
    io: CoroutineDispatcher = Dispatchers.IO,
): CameraState = try {
    val settings = MsgrSettingsStore.load(context, io)
    withContext(io) {
        CameraState.initial(FlashMode.fromKey(settings.cameraFlash()), settings.cameraGrid())
    }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (Keystore, I/O) opens the camera with its defaults.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "camera_settings_open_failed", e)
    CameraState.initial()
}

/**
 * Writes a flash or grid change to msgr.settings on a process-lived scope, so closing the camera right after a tap
 * cannot cancel the write; a failure is logged as an event and the choice only lasts this session.
 */
private fun persist(
    context: Context,
    write: (MsgrSettingsStore) -> Unit,
) {
    CameraSettingsWrites.scope.launch {
        try {
            write(MsgrSettingsStore.load(context))
        } catch (
            // detekt TooGenericExceptionCaught: any Keystore or I/O failure is reported the same way.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            MsgrLogger.error(LOG_TAG, "camera_settings_write_failed", e)
        }
    }
}

/** One writer for the camera's settings changes, alive as long as the process. */
private object CameraSettingsWrites {
    // detekt InjectDispatcher: a process-lifetime writer of small encrypted-preferences commits (disk I/O).
    @Suppress("InjectDispatcher")
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

/** The app's details page in system Settings, where a refused CAMERA can be allowed (FindContactsRoute's idiom). */
internal fun openAppSettings(context: Context) {
    val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        MsgrLogger.warn(LOG_TAG, "camera_settings_unavailable")
    }
}

private const val LOG_TAG = "msgr.camera"
