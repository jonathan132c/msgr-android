package app.msgr.android.ui.camera

import android.os.SystemClock
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import app.msgr.android.R
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.core.camera.CameraState
import app.msgr.core.camera.CaptureMode
import app.msgr.core.camera.Focus
import app.msgr.core.camera.FocusPoint
import app.msgr.core.camera.FocusRules
import app.msgr.core.camera.RecordingAnnouncement
import app.msgr.core.camera.RecordingTrigger
import app.msgr.core.camera.ZoomStop
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Whether the camera may be used: the runtime ask is up, it was granted, or it was refused. */
enum class CameraAccess {
    Asking,
    Granted,
    Denied,
}

/**
 * A problem the viewfinder shows instead of failing silently: the camera would not bind, a photo failed, or
 * (MSGR-31.13-ANDROID) a scanned username link could not be looked up.
 */
enum class CameraNotice {
    BindFailed,
    CaptureFailed,
    RecordFailed,
    QrUserNotFound,
}

/**
 * A recording in progress (MSGR-31.5-ANDROID): [elapsedMs] on the controller's clock, whether it records [audio], the
 * live region's [announcement], and how it was started ([trigger]: a Video-mode tap or a Photo-mode hold).
 */
@Immutable
data class RecordingUi(
    val elapsedMs: Long,
    val audio: Boolean,
    val announcement: RecordingAnnouncement?,
    val trigger: RecordingTrigger = RecordingTrigger.TAP,
)

/**
 * What the stateless [CameraScreen] shows (MSGR-31.3-ANDROID): the camera [state], the zoom stops the bound lens
 * supports, the permission, a problem, whether a photo is being taken, the front lens's white screen flash,
 * (MSGR-31.5-ANDROID) the recording in progress, if any, and (MSGR-31.13-ANDROID) the [qr] chip for the code the
 * camera last read.
 */
@Immutable
data class CameraUi(
    val state: CameraState,
    val zoomStops: List<ZoomStop> = emptyList(),
    val access: CameraAccess = CameraAccess.Granted,
    val notice: CameraNotice? = null,
    val capturing: Boolean = false,
    val screenFlash: Boolean = false,
    val recording: RecordingUi? = null,
    val qr: CameraQrChip? = null,
)

/** The review placeholder's capture (CameraReviewScreen): still decrypting, decoded, a video clip, or unreadable. */
sealed interface ReviewPhoto {
    data object Loading : ReviewPhoto

    class Shown(
        val image: ImageBitmap,
    ) : ReviewPhoto

    /** A recorded clip (MSGR-31.5-ANDROID), kept encrypted; the placeholder names it and never decodes it. */
    data object Video : ReviewPhoto

    data object Failed : ReviewPhoto
}

/** Every user action on the camera screen; the route binds them to the session, the store and navigation. */
// detekt TooManyFunctions: one callback per control of the artboard, MSGR-31.5's mode, hold and drag, and
// MSGR-31.13's two QR chip actions (all default no-ops).
@Suppress("TooManyFunctions")
interface CameraActions {
    fun onClose()

    fun onCycleFlash()

    fun onToggleGrid()

    /** A pill tap or a pinch: the route clamps [ratio] into the lens's range. */
    fun onZoom(ratio: Float)

    fun onPickPhoto()

    fun onShutter()

    fun onFlip()

    /** A tap (meter once) or, with [lock], a long press (lock until the next tap) at [point] in viewfinder pixels. */
    fun onFocus(
        point: FocusPoint,
        lock: Boolean,
    )

    fun onOpenSettings()

    /** The white screen flash has been drawn: the capture waiting on it may go ahead. */
    fun onScreenFlashDrawn() = Unit

    /** A Photo / Video pill (MSGR-31.5-ANDROID); ignored while recording, so no capture is discarded. */
    fun onMode(mode: CaptureMode) = Unit

    /** The shutter held past the long-press timeout in Photo mode: record while held (MSGR-31.5-ANDROID). */
    fun onShutterHold() = Unit

    /** The finger lifted (or the gesture was cancelled) after [onShutterHold]: stop and keep the clip. */
    fun onShutterRelease() = Unit

    /**
     * While holding, the finger is [doublings] x CameraDimens.holdZoomDoubling above where the hold started: zoom in,
     * doubling the hold's starting ratio per unit (MSGR-31.5-ANDROID).
     */
    fun onHoldDrag(doublings: Float) = Unit

    /** MSGR-31.13-ANDROID: the QR chip of a msgr code was tapped. */
    fun onQrTap() = Unit

    /** MSGR-31.13-ANDROID: Copy on the chip of any other code. */
    fun onQrCopy() = Unit
}

/** Whether motion is on (Remove animations off), and the press indication the controls use while it is. */
@Immutable
class CameraStyle(
    val motion: Boolean,
    indication: Indication?,
) {
    /** The theme's press indication, or none with motion off: no 1dp growth, no highlight. */
    val pressIndication: Indication? = indication.takeIf { motion }
}

/**
 * The camera per Camera.dc.html: the viewfinder fills the screen above a 188dp control area (taller only when a large
 * font needs it) with 28dp bottom corners; always-dark chrome in both themes. On a tablet in landscape (at least 600dp
 * wide and wider than tall) it is a large centred sheet with the control area at the end edge. [preview] draws the live
 * camera; [clock] times the focus square (tests pin it).
 */
@Composable
fun CameraScreen(
    ui: CameraUi,
    actions: CameraActions,
    preview: @Composable () -> Unit = {},
    clock: () -> Long = SystemClock::uptimeMillis,
) {
    val style = CameraStyle(rememberMotionEnabled(), LocalIndication.current)
    BoxWithConstraints(
        modifier =
        Modifier
            .fillMaxSize()
            .background(CameraDimens.background)
            .testTag(CameraTags.SCREEN),
    ) {
        if (maxWidth >= CameraDimens.tabletMinWidth && maxWidth > maxHeight) {
            TabletCamera(ui, actions, preview, clock, style)
        } else {
            PhoneCamera(ui, actions, preview, clock, style)
        }
        if (ui.screenFlash) ScreenFlashOverlay(onDrawn = actions::onScreenFlashDrawn)
    }
}

@Composable
private fun PhoneCamera(
    ui: CameraUi,
    actions: CameraActions,
    preview: @Composable () -> Unit,
    clock: () -> Long,
    style: CameraStyle,
) {
    val radius = CameraDimens.viewfinderBottomRadius
    val corners = RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
    Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Viewfinder(ui, actions, preview, clock, Modifier.fillMaxSize().clip(corners))
            Overlays(ui, actions, style, CameraDimens.zoomChipBottom - CameraDimens.controlArea)
        }
        // At least 188dp, and taller when a large font makes the hint need more than the artboard's line.
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = CameraDimens.controlArea)
                .testTag(CameraTags.CONTROL_AREA),
        ) {
            CameraModePills(
                ui.state.mode,
                actions,
                style,
                Modifier.align(Alignment.TopCenter).padding(top = CameraDimens.modeTop - pillInset),
            )
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = CameraDimens.modeTop + CameraDimens.modePillHeight + CameraDimens.captureRowTop)
                    .padding(horizontal = CameraDimens.captureRowSide),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CaptureRow(ui, actions, style)
            }
            Hint(
                ui,
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = hintTop)
                    .padding(horizontal = CameraDimens.captureRowSide),
            )
        }
    }
}

@Composable
private fun TabletCamera(
    ui: CameraUi,
    actions: CameraActions,
    preview: @Composable () -> Unit,
    clock: () -> Long,
    style: CameraStyle,
) {
    Row(
        modifier =
        Modifier
            .fillMaxSize()
            // An edge-to-edge route: the sheet keeps its margin clear of the navigation bar, like the phone layout.
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(CameraDimens.sheetMargin)
            .clip(RoundedCornerShape(CameraDimens.sheetRadius)),
    ) {
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Viewfinder(ui, actions, preview, clock, Modifier.fillMaxSize())
            Overlays(ui, actions, style, CameraDimens.topRowSide)
        }
        Column(
            modifier =
            Modifier
                .width(CameraDimens.controlArea)
                .fillMaxHeight()
                .testTag(CameraTags.CONTROL_AREA),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CameraDimens.captureRowTop, Alignment.CenterVertically),
        ) {
            CameraModePills(ui.state.mode, actions, style)
            CaptureRow(ui, actions, style)
            Hint(ui)
        }
    }
}

/** The picker, the shutter and Flip, in that order along the control area's main axis. */
@Composable
private fun CaptureRow(
    ui: CameraUi,
    actions: CameraActions,
    style: CameraStyle,
) {
    CameraPickerButton(actions, style)
    CameraShutter(ui, actions, style, enabled = ui.access == CameraAccess.Granted && !ui.capturing)
    CameraFlipButton(ui.state.lens, actions, style)
}

/**
 * The top row, the status chip and (once bound) the zoom pills [zoomBottom] above the viewfinder's bottom, with the
 * QR chip (MSGR-31.13-ANDROID) centred above the pills.
 */
@Composable
private fun Overlays(
    ui: CameraUi,
    actions: CameraActions,
    style: CameraStyle,
    zoomBottom: Dp,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        CameraTopRow(
            ui.state.flash,
            ui.state.grid,
            actions,
            style,
            Modifier.fillMaxWidth().padding(top = CameraDimens.topRowTop),
        )
        CameraStatusChip(ui.recording, style, Modifier.align(Alignment.TopCenter).padding(top = CameraDimens.statusTop))
        if (ui.access == CameraAccess.Granted) {
            CameraZoomPills(
                ui.zoomStops,
                ui.state.zoomRatio,
                actions,
                style,
                Modifier.align(Alignment.BottomCenter).padding(bottom = zoomBottom),
            )
            ui.qr?.let {
                CameraQrChipView(
                    it,
                    actions,
                    style,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = zoomBottom + CameraDimens.qrChipAbovePills),
                )
            }
        }
    }
}

/**
 * The viewfinder: the live preview (only while access is granted, so a refused camera is never a black viewfinder),
 * the grid, the focus square, and the gestures — tap to meter, long press to lock, pinch to zoom, drag down to close.
 */
@Composable
private fun Viewfinder(
    ui: CameraUi,
    actions: CameraActions,
    preview: @Composable () -> Unit,
    clock: () -> Long,
    modifier: Modifier,
) {
    var focus by remember { mutableStateOf<Focus>(Focus.Idle) }
    LaunchedEffect(focus) {
        val wait = FocusRules.hideAfter(focus, clock()) ?: return@LaunchedEffect
        delay(wait)
        focus = Focus.Idle
    }
    val current by rememberUpdatedState(actions)
    val zoom by rememberUpdatedState(ui.state.zoomRatio)
    val dismissPx = with(LocalDensity.current) { CameraDimens.dismissDrag.toPx() }
    val live = ui.access == CameraAccess.Granted
    // MSGR-11.221: the focus gestures exist only over a live camera, so only then does the description offer them.
    val description = stringResource(if (live) R.string.camera_viewfinder else R.string.camera_viewfinder_inactive)
    Box(
        modifier =
        modifier
            .testTag(CameraTags.VIEWFINDER)
            .semantics { contentDescription = description }
            .pointerInput(live) {
                if (!live) return@pointerInput
                detectTapGestures(
                    onTap = { at ->
                        val point = FocusPoint(at.x, at.y)
                        focus = FocusRules.tap(point, clock())
                        current.onFocus(point, lock = false)
                    },
                    onLongPress = { at ->
                        val point = FocusPoint(at.x, at.y)
                        focus = FocusRules.longPress(point)
                        current.onFocus(point, lock = true)
                    },
                )
            }.pointerInput(dismissPx) {
                pinchOrDismiss({ factor -> current.onZoom(zoom * factor) }, { current.onClose() }, dismissPx)
            },
    ) {
        if (live) preview()
        if (ui.state.grid) CameraGrid()
        FocusRules.shownAt(focus, clock())?.let { CameraFocusSquare(it) }
        CameraMessage(ui, actions, Modifier.align(Alignment.Center))
    }
}

/**
 * Two fingers zoom by their spread; one finger dragged down past [dismissPx] closes the camera (the ticket's swipe
 * down). Once a single finger moves past the touch slop its moves are consumed, so the drag is never also a tap.
 */
private suspend fun PointerInputScope.pinchOrDismiss(
    onPinch: (Float) -> Unit,
    onDismiss: () -> Unit,
    dismissPx: Float,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var dragY = 0f
        var travel = 0f
        var pinched = false
        do {
            val event = awaitPointerEvent()
            val down = event.changes.count { it.pressed }
            if (down >= 2) {
                pinched = true
                val factor = event.calculateZoom()
                if (factor != 1f) {
                    onPinch(factor)
                    event.changes.forEach { it.consume() }
                }
            } else if (!pinched) {
                val move = event.changes.firstOrNull()?.positionChange() ?: continue
                dragY += move.y
                travel += abs(move.x) + abs(move.y)
                if (travel > viewConfiguration.touchSlop) event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
        if (!pinched && dragY > dismissPx) onDismiss()
    }
}

@Composable
private fun Hint(
    ui: CameraUi,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(hintRes(ui)),
        style = CameraDimens.hintStyle,
        color = CameraDimens.hintInk,
        textAlign = TextAlign.Center,
        modifier = modifier.testTag(CameraTags.HINT),
    )
}

/** How far the 44dp touch box of a 32dp pill reaches above the pill: (44 - 32) / 2. */
private val pillInset = (MinTouchTarget - CameraDimens.modePillHeight) / 2

/** The hint's top inside the control area: under the capture row, which is centred on the 84dp shutter. */
private val hintTop =
    CameraDimens.modeTop + CameraDimens.modePillHeight + CameraDimens.captureRowTop + CameraDimens.shutter +
        CameraDimens.hintTop
