package app.msgr.android.ui.call

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.os.Build
import android.util.Rational
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.R
import app.msgr.android.calls.CallLaunch
import app.msgr.android.calls.CallPermissions
import app.msgr.android.calls.CallRequest
import app.msgr.android.calls.CallRuntime
import app.msgr.android.calls.CallView
import app.msgr.android.calls.RequestCallPermissions
import app.msgr.android.messaging.Messaging
import app.msgr.core.calls.CallState
import app.msgr.core.chatlist.ChatListFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * The call destination (MSGR-8.2-ANDROID): [SecureCallScreen] over the process-wide [CallRuntime]. It carries out
 * [CallLaunch]'s request — placing a call or answering one — after asking for RECORD_AUDIO (and CAMERA for video) at
 * that first use, and closes ([onClose]) once there is no call left to show. "Minimize call" enters
 * picture-in-picture; the duration ticks once a second while connected.
 */
@Composable
fun CallRoute(
    onClose: () -> Unit,
    clock: () -> Long = System::currentTimeMillis,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val runtime by produceState<CallRuntime?>(initialValue = null, app) {
        value = Messaging.guarded("call_runtime_failed") { Messaging.get(app)?.calls }
    }
    val view by remember(runtime) { runtime?.state ?: flowOf(CallView()) }.collectAsState(initial = CallView())
    val request by CallLaunch.request.collectAsState()
    val pip by CallLaunch.pictureInPicture.collectAsState()
    val runner = remember(app) { RequestRunner(app) }
    val scope = rememberCoroutineScope()
    val permissions =
        rememberLauncherForActivityResult(RequestCallPermissions()) {
            runner.onPermissions(runtime, scope)
        }
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) runtime?.setCamera(true)
        }

    LaunchedEffect(runtime, request) {
        val ready = runtime ?: return@LaunchedEffect
        val next = request ?: return@LaunchedEffect
        CallLaunch.consume(next)
        runner.begin(ready, next, scope, permissions)
    }
    // The machine stays Ended after a call until the next one is placed, so a request still being carried out (the
    // permission dialog, the TURN fetch, the offer) never closes the screen on the last call's Ended state.
    val state = view.call.state
    CloseWhenDone(state, settled = runtime != null && request == null && !runner.busy, onClose)
    // A connected call auto-enters picture-in-picture when the user leaves the app; nothing else on screen does.
    val connected = state == CallState.Connected
    DisposableEffect(connected) {
        val activity = context.findActivity()
        activity?.setPictureInPictureParams(pipParams(activity, autoEnter = connected))
        onDispose { activity?.setPictureInPictureParams(pipParams(activity, autoEnter = false)) }
    }
    val now by produceState(clock(), view.call.connectedAt) {
        while (view.call.connectedAt != null) {
            value = clock()
            delay(SECOND_MS)
        }
    }
    SecureCallScreen(
        state = view.toUiState(now, pip, placing = runner.busy),
        actions = callActions(context, { runtime }, { view }, camera, runner::cancel),
        remoteVideo = view.remoteVideo?.let { track -> @Composable { VideoTile(track, mirror = false) } },
        localVideo = view.localVideo?.let { track -> @Composable { VideoTile(track, mirror = true) } },
    )
}

/**
 * Closes the call screen ([onClose]) once there is nothing to show: after a moment on "Call ended", or straight away
 * when no call exists. Only while [settled] — the runtime is ready and no request is pending or being carried out.
 */
@Composable
private fun CloseWhenDone(
    state: CallState,
    settled: Boolean,
    onClose: () -> Unit,
) {
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(state, settled) {
        val ended = state == CallState.Ended && settled
        if (ended) delay(ENDED_LINGER_MS)
        if (ended || (state == CallState.Idle && settled)) close()
    }
}

/**
 * Carries out one [CallRequest]: straight away when the permissions are held, else after the system dialog. [busy]
 * is true from the request until the call is placed (or refused), so the screen does not close in between.
 */
private class RequestRunner(
    private val app: Context,
) {
    var busy by mutableStateOf(false)
        private set
    private var awaiting: CallRequest? = null
    private var job: Job? = null

    fun begin(
        runtime: CallRuntime,
        request: CallRequest,
        scope: CoroutineScope,
        permissions: ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>>,
    ) {
        val video =
            when (request) {
                is CallRequest.Outgoing -> request.video
                CallRequest.Answer -> runtime.state.value.call.video
                CallRequest.Show -> return
            }
        // One request at a time: a second Answer tap while the first answer is still being set up (TURN, the SDP)
        // would start a second answer() that closes the engine the first is negotiating with.
        if (busy) return
        val missing = CallPermissions.missing(app, video)
        busy = true
        if (missing.isEmpty()) {
            carryOut(runtime, request, scope)
        } else {
            awaiting = request
            permissions.launch(missing.toTypedArray())
        }
    }

    /** The permission dialog closed: without the microphone nothing can proceed (a ringing call is declined). */
    fun onPermissions(
        runtime: CallRuntime?,
        scope: CoroutineScope,
    ) {
        val next = awaiting
        awaiting = null
        if (next != null && runtime != null && CallPermissions.microphone(app)) {
            carryOut(runtime, next, scope)
            return
        }
        if (next == CallRequest.Answer) runtime?.decline()
        Toast.makeText(app, R.string.call_permission_needed, Toast.LENGTH_LONG).show()
        busy = false
    }

    private fun carryOut(
        runtime: CallRuntime,
        request: CallRequest,
        scope: CoroutineScope,
    ) {
        job =
            // The result updates UI state and may show a Toast after suspending on the runtime's I/O work.
            scope.launch(Dispatchers.Main.immediate) {
                try {
                    val ok =
                        Messaging.guarded("call_setup_failed") {
                            when (request) {
                                is CallRequest.Outgoing -> runtime.start(request.peerAci, request.video)
                                CallRequest.Answer -> runtime.answer()
                                CallRequest.Show -> true
                            }
                        } == true
                    if (!ok) Toast.makeText(app, R.string.call_start_failed, Toast.LENGTH_LONG).show()
                } finally {
                    // Cancelled by Leave too: the screen then closes on its own, without a "couldn't start" toast.
                    busy = false
                }
            }
    }

    /** Leave during setup: cancels the request being carried out (CallRuntime.start sends no offer once cancelled). */
    fun cancel() {
        job?.cancel()
    }
}

/** The screen's controls over [runtime]; turning the camera on asks for CAMERA first when it is not held. */
private fun callActions(
    context: Context,
    runtime: () -> CallRuntime?,
    view: () -> CallView,
    camera: ManagedActivityResultLauncher<String, Boolean>,
    cancelSetup: () -> Unit,
): CallActions = object : CallActions {
    override fun onMinimize() {
        val activity = context.findActivity() ?: return
        activity.enterPictureInPictureMode(pipParams(activity, autoEnter = true))
    }

    override fun onToggleMute() {
        runtime()?.setMuted(!view().muted)
    }

    override fun onToggleCamera() {
        val ready = runtime() ?: return
        when {
            view().cameraOn -> ready.setCamera(false)
            CallPermissions.camera(context) -> ready.setCamera(true)
            else -> camera.launch(Manifest.permission.CAMERA)
        }
    }

    // A Leave while the outgoing call is still being set up cancels that setup (no offer is sent); once the offer
    // is out, the machine is in progress and hangup ends it.
    override fun onLeave() {
        cancelSetup()
        runtime()?.hangup()
    }

    override fun onAnswer() = CallLaunch.request(CallRequest.Answer)

    override fun onDecline() {
        runtime()?.decline()
    }
}

/**
 * The runtime's view as the screen's plain state, the duration measured at [now]. While a new call is still being
 * [placing] the last call's Ended state reads as Calling, not "Call ended".
 */
private fun CallView.toUiState(
    now: Long,
    pip: Boolean,
    placing: Boolean,
): CallUiState = CallUiState(
    peerName = peerTitle,
    phase =
    when (call.state) {
        CallState.Idle, CallState.OutgoingRinging -> CallPhase.Calling
        CallState.IncomingRinging -> CallPhase.Incoming
        CallState.Connected -> CallPhase.Connected
        CallState.Ended -> if (placing) CallPhase.Calling else CallPhase.Ended
    },
    relayed = relayed,
    durationMs = call.connectedAt?.let { (now - it).coerceAtLeast(0L) } ?: 0L,
    video = call.video,
    muted = muted,
    cameraOn = cameraOn,
    remoteSpeaking = remoteSpeaking,
    localSpeaking = localSpeaking,
    selfInitials = selfName?.let(ChatListFormat::initials).orEmpty(),
    compact = pip,
)

/**
 * The picture-in-picture parameters for the call screen: the portrait aspect ratio, the window's visible bounds as the
 * source-rect hint (the call fills the window, so that is where the PiP animation starts), and — on Android 12+ —
 * auto-enter while [autoEnter], so leaving the app mid-call shrinks the call instead of hiding it.
 */
private fun pipParams(
    activity: Activity,
    autoEnter: Boolean,
): PictureInPictureParams {
    val bounds = Rect()
    activity.window.decorView.getGlobalVisibleRect(bounds)
    val builder =
        PictureInPictureParams.Builder()
            .setAspectRatio(Rational(PIP_WIDTH, PIP_HEIGHT))
            .setSourceRectHint(bounds.takeUnless { it.isEmpty })
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(autoEnter)
    return builder.build()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** How long "Call ended" shows before the screen closes. */
private const val ENDED_LINGER_MS = 1_500L
private const val SECOND_MS = 1_000L

/** The picture-in-picture window's portrait aspect ratio. */
private const val PIP_WIDTH = 9
private const val PIP_HEIGHT = 16
