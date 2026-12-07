package app.msgr.android.ui.camera

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.core.view.WindowCompat
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.core.camera.FocusPoint
import kotlin.math.roundToInt

/** The rule-of-thirds overlay (MSGR-31.3-ANDROID): two white-18% lines each way, decoration only. */
@Composable
internal fun CameraGrid(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize().testTag(CameraTags.GRID)) {
        val stroke = CameraDimens.gridStroke.toPx()
        listOf(size.width / THIRDS, size.width * 2 / THIRDS).forEach { x ->
            drawLine(CameraDimens.gridLine, Offset(x, 0f), Offset(x, size.height), stroke)
        }
        listOf(size.height / THIRDS, size.height * 2 / THIRDS).forEach { y ->
            drawLine(CameraDimens.gridLine, Offset(0f, y), Offset(size.width, y), stroke)
        }
    }
}

/** The 78dp focus square centred on [point] (viewfinder pixels); decoration, the viewfinder carries the action. */
@Composable
internal fun CameraFocusSquare(point: FocusPoint) {
    val half = with(LocalDensity.current) { (CameraDimens.focusSquare / 2).toPx() }
    Box(
        modifier =
        Modifier
            .offset { IntOffset((point.x - half).roundToInt(), (point.y - half).roundToInt()) }
            .size(CameraDimens.focusSquare)
            .border(CameraDimens.focusBorder, CameraDimens.focusInk, RoundedCornerShape(CameraDimens.focusRadius))
            .testTag(CameraTags.FOCUS),
    )
}

/**
 * The front lens's white screen flash: a full-screen white layer with the window at full brightness while it is
 * composed (the previous brightness back after). [onDrawn] runs from each draw pass, so the capture waiting on it
 * knows a white frame exists rather than assuming one.
 */
@Composable
internal fun ScreenFlashOverlay(onDrawn: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val before = window?.attributes?.screenBrightness
        window?.let { it.attributes = it.attributes.apply { screenBrightness = BRIGHTNESS_OVERRIDE_FULL } }
        onDispose {
            if (window != null && before != null) {
                window.attributes = window.attributes.apply { screenBrightness = before }
            }
        }
    }
    val drawn by rememberUpdatedState(onDrawn)
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(CameraDimens.screenFlash)
            .drawWithContent {
                drawContent()
                drawn()
            }
            .testTag(CameraTags.SCREEN_FLASH),
    )
}

/**
 * Light status-bar AND navigation-bar icons over the always-dark camera and review in either theme (MSGR-11.221: the
 * navigation bar sits over the same black chrome), each bar's app-wide value back when they leave
 * (StoryViewerStatusBarIcons' pattern; keyed on the theme so a live switch re-applies it after SystemBarsFollowTheme).
 */
@Composable
internal fun CameraStatusBarIcons() = BarIconsWhileComposed(navigationToo = true) { false }

/**
 * MSGR-31.13-ANDROID: the theme's status-bar icons while a QR sheet ([CameraQrSheetView]) draws the theme background
 * over the camera — dark icons on the light theme, light on the dark — so they never vanish into a near-white bar;
 * the camera's own light icons ([CameraStatusBarIcons]) are back when the sheet leaves.
 */
@Composable
internal fun ThemeStatusBarIcons() = BarIconsWhileComposed(navigationToo = false) { dark -> !dark }

/**
 * The one body behind [CameraStatusBarIcons] and [ThemeStatusBarIcons] (MSGR-11.222-ANDROID): while composed, the
 * status bar's — and with [navigationToo] the navigation bar's — `isAppearanceLight…` (true = dark icons) is
 * [darkIcons] of the current theme's darkness; each bar's previous value is back when it leaves. Keyed on the theme so
 * a live switch re-applies it after SystemBarsFollowTheme.
 */
@Composable
private fun BarIconsWhileComposed(
    navigationToo: Boolean,
    darkIcons: (dark: Boolean) -> Boolean,
) {
    val view = LocalView.current
    val dark = MsgrColors.current.isDark
    DisposableEffect(view, dark) {
        val window = view.context.findActivity()?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val icons = darkIcons(dark)
        val statusBefore = bars?.isAppearanceLightStatusBars
        val navigationBefore = if (navigationToo) bars?.isAppearanceLightNavigationBars else null
        bars?.isAppearanceLightStatusBars = icons
        if (navigationToo) bars?.isAppearanceLightNavigationBars = icons
        onDispose {
            if (bars != null && statusBefore != null) bars.isAppearanceLightStatusBars = statusBefore
            if (bars != null && navigationBefore != null) bars.isAppearanceLightNavigationBars = navigationBefore
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val THIRDS = 3f
