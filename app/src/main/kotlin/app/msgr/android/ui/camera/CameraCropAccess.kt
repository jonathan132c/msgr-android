package app.msgr.android.ui.camera

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.NormRect
import kotlin.math.roundToInt

/**
 * The Free crop frame's non-touch path (MSGR-11.259-ANDROID): the corner drag has no way for TalkBack or Switch Access
 * to reach, so the frame is one focusable node, "Crop frame", that speaks its four edges in percent and offers eight
 * custom actions, each moving one edge in or out by [CameraSendDimens.CROP_NUDGE_FRACTION] through
 * [CameraEditState.setFreeRect], the same write the drag makes. An action that cannot move its edge answers false.
 * [rect] reads the frame's current rectangle each time. The drag layer is unchanged, and no hardware-keyboard path is
 * added here. Applied only to a Free frame that is enabled, so a preset's frame and a frozen send have no actions.
 */
@Composable
internal fun Modifier.freeCropSemantics(
    state: CameraEditState,
    rect: () -> NormRect,
): Modifier {
    val frame = stringResource(R.string.camera_edit_crop_frame)
    val now = rect()
    val spoken =
        stringResource(
            R.string.camera_edit_crop_frame_state,
            percent(now.left),
            percent(now.top),
            percent(now.right),
            percent(now.bottom),
        )

    fun move(
        edge: CropEdge,
        direction: Float,
        label: String,
    ) = CustomAccessibilityAction(label) {
        val before = rect()
        val after = nudgedEdge(before, edge, direction * CameraSendDimens.CROP_NUDGE_FRACTION)
        (after != before).also { moved -> if (moved) state.setFreeRect(after) }
    }

    val actions =
        listOf(
            move(CropEdge.Left, 1f, stringResource(R.string.camera_edit_crop_left_right)),
            move(CropEdge.Left, -1f, stringResource(R.string.camera_edit_crop_left_left)),
            move(CropEdge.Top, 1f, stringResource(R.string.camera_edit_crop_top_down)),
            move(CropEdge.Top, -1f, stringResource(R.string.camera_edit_crop_top_up)),
            move(CropEdge.Right, -1f, stringResource(R.string.camera_edit_crop_right_left)),
            move(CropEdge.Right, 1f, stringResource(R.string.camera_edit_crop_right_right)),
            move(CropEdge.Bottom, -1f, stringResource(R.string.camera_edit_crop_bottom_up)),
            move(CropEdge.Bottom, 1f, stringResource(R.string.camera_edit_crop_bottom_down)),
        )
    return semantics {
        contentDescription = frame
        stateDescription = spoken
        customActions = actions
    }
}

private fun percent(fraction: Float): Int = (fraction * PERCENT).roundToInt()

private const val PERCENT = 100
