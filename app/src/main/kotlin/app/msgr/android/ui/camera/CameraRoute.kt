package app.msgr.android.ui.camera

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.Choreographer
import androidx.activity.compose.BackHandler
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
import app.msgr.core.camera.CaptureMode
import app.msgr.core.camera.FlashMode
import app.msgr.core.camera.FocusPoint
import app.msgr.core.camera.HoldZoom
import app.msgr.core.camera.RecordingTrigger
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
 * capture cache and handed to [onCaptured] with its id; nothing reaches MediaStore. A video (MSGR-31.5-ANDROID: a
 * Video-mode tap to start and stop, or a Photo-mode hold) goes the same way, sealed from the recorder's temp file.
 * [lifecycleOwner] is the nav entry the camera binds to.
 *
 * MSGR-31.13-ANDROID: while the camera is open its frames are also QR-decoded ([CameraSession.setQrListener]); a code
 * shows its chip ([CameraQr]). A username link's chip opens [onOpenContact] with its conversation id, a joined group
 * [onOpenConversation]; a desktop link, a group invite and a safety number open their sheet over the camera.
 *
 * [onPickPhoto] (MSGR-31.11-ANDROID) null: the photo picker button opens the camera's own Photo Picker into its review;
 * set: the button hands off to it instead (Stories: the story composer's picker).
 */
// detekt LongParameterList: the nav entry, its four exits and the picker hand-off; they are separate callbacks the nav
// graph wires, and a holder type would only move the same names.
@Suppress("LongParameterList")
@Composable
fun CameraRoute(
    lifecycleOwner: LifecycleOwner,
    onClose: () -> Unit,
    onCaptured: (String) -> Unit,
    onOpenContact: (String) -> Unit = {},
    onOpenConversation: (String) -> Unit = {},
    onPickPhoto: (() -> Unit)? = null,
) {
    SecureWindow()
    CameraStatusBarIcons()
    val context = LocalContext.current.applicationContext
    // The stored flash and grid are read before the first frame of controls, off the main thread (Keystore IPC); the
    // recorder's temp directory is created there too, so a recording's start on the main thread does no disk I/O.
    val start by produceState<CameraState?>(null, context) {
        prepareVideoTemp(context)
        value = storedCameraState(context)
    }
    val opening = start
    if (opening == null) {
        Box(Modifier.fillMaxSize().background(CameraDimens.background))
        return
    }
    CameraContent(
        opening,
        lifecycleOwner,
        CameraExits(onClose, onCaptured, onOpenContact, onOpenConversation, onPickPhoto),
    )
}

/**
 * Where the camera leaves to: close, a capture's review, a scanned contact's profile, a joined group's chat, and (when
 * set) the photo picker button's hand-off.
 */
private class CameraExits(
    val close: () -> Unit,
    val captured: (String) -> Unit,
    val contact: (String) -> Unit,
    val conversation: (String) -> Unit,
    val pick: (() -> Unit)?,
)

@Composable
private fun CameraContent(
    opening: CameraState,
    owner: LifecycleOwner,
    exits: CameraExits,
) {
    // The preview view is built on the activity's context (display rotation); files and settings use the app's.
    val activity = LocalContext.current
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    val leave by rememberUpdatedState(exits)
    val camera =
        remember(activity) {
            val session = CameraSessions.factory(activity)
            val store = CaptureStore(context)
            val capture = Capture(scope, store, session, onCaptured = { id -> leave.captured(id) })
            val video = CameraRecordingFlow(scope, store, session, SystemClock::uptimeMillis) { leave.captured(it) }
            val qr = CameraQr(context, scope)
            CameraController(opening, context, session, capture, video, qr, { leave.close() }) { id ->
                leave.contact(id)
            }
        }
    val ask = rememberLauncherForActivityResult(RequestCameraPermission()) { camera.onPermission(it) }
    LaunchedEffect(Unit) { if (camera.access != CameraAccess.Granted) ask.launch(Unit) }
    RegrantOnResume(owner, context) { camera.onPermission(true) }
    // RECORD_AUDIO is asked once, at the first video started from Video mode; that video starts with the answer.
    val askMic = rememberLauncherForActivityResult(RequestRecordAudioPermission()) { camera.onMicAnswered() }
    camera.askMic = { askMic.launch(Unit) }
    StopRecordingOnStop(owner) { camera.onLifecycleStop() }
    DisposableEffect(camera) { onDispose { camera.discardRecording() } }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) camera.onPicked(uri)
        }
    camera.pickPhoto = {
        leave.pick?.invoke() ?: pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    // No preview is bound while access is refused; a lens change rebinds. MSGR-11.222-ANDROID: nor under a full-screen
    // QR sheet, unless a photo or video is still in flight (unbinding would end it); closing the sheet binds again.
    val granted = camera.access == CameraAccess.Granted
    val lens = camera.state.lens
    val sheet = camera.qr.sheet
    val bound = granted && (sheet == null || camera.inFlight)
    DisposableEffect(bound, lens, owner) {
        if (bound) camera.bind(owner)
        onDispose { if (bound) camera.unbind(parked = camera.qr.sheet != null) }
    }
    // MSGR-31.13-ANDROID: codes are read while the viewfinder shows, not under a sheet the chip opened.
    val scanning = granted && sheet == null
    DisposableEffect(scanning) {
        camera.scanQr(scanning)
        onDispose { camera.scanQr(false) }
    }
    BackHandler(enabled = sheet != null) { camera.qr.closeSheet() }
    if (sheet != null) {
        CameraQrSheetView(sheet, onBack = camera.qr::closeSheet, onJoined = { id -> leave.conversation(id) })
        return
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
// detekt TooManyFunctions: it IS the screen's CameraActions (sixteen callbacks) plus the route's hooks.
// LongParameterList: the opening state, the session, the capture writer, the recording flow, the QR state and two
// exits.
@Suppress("TooManyFunctions", "LongParameterList")
private class CameraController(
    opening: CameraState,
    private val context: Context,
    private val session: CameraSession,
    private val capture: Capture,
    private val video: CameraRecordingFlow,
    val qr: CameraQr,
    private val close: () -> Unit,
    private val openContact: (String) -> Unit,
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

    /** The RECORD_AUDIO request, set by the route once its launcher exists. */
    var askMic: () -> Unit = {}

    // The zoom a Photo-mode hold started at; dragging up multiplies it.
    private var holdZoom = CameraState.DEFAULT_ZOOM

    val previewView get() = session.previewView()

    fun ui(): CameraUi = CameraUi(
        state = state,
        zoomStops = range?.let(ZoomPills::of).orEmpty(),
        access = access,
        notice = notice,
        capturing = capturing || video.finishing,
        screenFlash = screenFlash,
        recording = video.ui,
        qr = qr.chip,
    )

    /** MSGR-31.13-ANDROID: start or stop reading QR codes from the bound lens's frames. */
    fun scanQr(on: Boolean) = session.setQrListener(if (on) qr::onDecoded else null)

    fun onPermission(granted: Boolean) {
        access = if (granted) CameraAccess.Granted else CameraAccess.Denied
    }

    // Unbound under a QR sheet (MSGR-11.222-ANDROID): the rebind after it keeps what the camera showed.
    private var parked = false

    /** Binds [state]'s lens; its zoom is re-applied. A notice clears, except across a QR sheet's unbind/rebind. */
    fun bind(owner: LifecycleOwner) {
        if (!parked || notice == CameraNotice.BindFailed) notice = null
        parked = false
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

    /** Unbinds the session; [parked] when a QR sheet covers the viewfinder and closing it binds again. */
    fun unbind(parked: Boolean) {
        this.parked = parked
        session.unbind()
    }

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
        when {
            capturing || video.finishing || access != CameraAccess.Granted -> Unit
            // A tap stops a Video-mode recording; an accessibility click during a hold stops it like the release.
            video.recording -> if (video.trigger == RecordingTrigger.HOLD) video.release() else video.tapStop()
            state.mode == CaptureMode.VIDEO -> startVideo()
            else -> photo()
        }
    }

    /** Video mode's first video asks for RECORD_AUDIO once (the answer starts it); every later one starts at once. */
    private fun startVideo() {
        if (!MicPermission.check(context) && !MicPermission.asked) {
            MicPermission.asked = true
            askMic()
        } else {
            record(RecordingTrigger.TAP)
        }
    }

    private fun photo() {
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
        video.onFlip()
        qr.clear()
    }

    override fun onMode(mode: CaptureMode) {
        state = state.withMode(mode, recording = video.recording || video.finishing)
    }

    override fun onShutterHold() {
        if (busy || access != CameraAccess.Granted || state.mode != CaptureMode.PHOTO) return
        holdZoom = state.zoomRatio
        record(RecordingTrigger.HOLD)
    }

    /** A photo, a recording or a recording's finalize in progress: the shutter starts nothing new. */
    private val busy get() = capturing || video.recording || video.finishing

    /** [busy] read from snapshot state only (a recording's ui), so the route recomposes when the capture ends. */
    val inFlight get() = capturing || video.ui != null

    override fun onShutterRelease() {
        if (video.trigger == RecordingTrigger.HOLD) video.release()
    }

    override fun onHoldDrag(doublings: Float) {
        if (video.trigger == RecordingTrigger.HOLD) onZoom(HoldZoom.ratio(holdZoom, doublings, 1f))
    }

    /** The RECORD_AUDIO answer: the video the user asked for starts now, silent when refused. */
    fun onMicAnswered() {
        if (state.mode == CaptureMode.VIDEO && access == CameraAccess.Granted) record(RecordingTrigger.TAP)
    }

    fun onLifecycleStop() = video.onLifecycleStop()

    fun discardRecording() = video.discard()

    private fun record(trigger: RecordingTrigger) {
        notice = null
        val audio = MicPermission.check(context)
        video.start(trigger, audio, torch = state.flash == FlashMode.ON) { notice = CameraNotice.RecordFailed }
    }

    override fun onQrTap() {
        if (notice == CameraNotice.QrUserNotFound) notice = null
        qr.tap(openContact) { notice = CameraNotice.QrUserNotFound }
    }

    override fun onQrCopy() = qr.copy()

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
 * Calls [onStop] when [owner] goes to ON_STOP (MSGR-31.5-ANDROID): an incoming call, Home or the screen locking stop
 * a recording and keep what was captured, which then opens in review.
 */
@Composable
private fun StopRecordingOnStop(
    owner: LifecycleOwner,
    onStop: () -> Unit,
) {
    val stop by rememberUpdatedState(onStop)
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) stop() }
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

/** Creates the recorder's temp directory (MSGR-31.5-ANDROID) on [io], before any recording can start. */
private suspend fun prepareVideoTemp(
    context: Context,
    io: CoroutineDispatcher = Dispatchers.IO,
) = withContext(io) { CaptureStore.prepareVideoTemp(context) }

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

/**
 * One writer for the camera's settings changes, alive as long as the process. Its dispatcher runs one write at a time
 * in launch order, so the last of several quick Flash or Grid taps is the value stored.
 */
private object CameraSettingsWrites {
    // detekt InjectDispatcher: a process-lifetime writer of small encrypted-preferences commits (disk I/O).
    @Suppress("InjectDispatcher")
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
}

private const val LOG_TAG = "msgr.camera"
