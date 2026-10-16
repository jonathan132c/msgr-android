package app.msgr.android.ui.call

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.ConversationFormat

/**
 * The call's two tiles (MSGR-8.2-ANDROID, Call artboard): the peer's large tile — their video, else their initials on
 * the artboard's blue tile, turning to the accent "speaking" tile with its 2dp border while they talk — and this
 * device's small tile in its corner, with "Camera off" while the camera is off. Each carries the artboard's label chip.
 */
@Composable
internal fun CallTiles(
    state: CallUiState,
    remoteVideo: (@Composable () -> Unit)?,
    localVideo: (@Composable () -> Unit)?,
    modifier: Modifier,
) {
    Box(modifier = modifier) {
        Tile(
            initials = ChatListFormat.initials(state.peerName),
            speaking = state.remoteSpeaking,
            label = remoteLabel(state),
            video = remoteVideo,
            background = MsgrColors.callRemoteTile,
            initialsColor = MsgrColors.callRemoteInitials,
            modifier = Modifier.fillMaxSize().testTag(CallTags.REMOTE_TILE),
        )
        // Picture-in-picture shows only the peer: the fixed-size self tile would cover most of so small a window.
        if (!state.compact) {
            Tile(
                initials = state.selfInitials.ifBlank { stringResource(R.string.call_self) },
                speaking = state.localSpeaking,
                label = selfLabel(state),
                video = localVideo.takeIf { state.cameraOn },
                background = MsgrColors.surface2,
                initialsColor = MsgrColors.text,
                modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(MsgrDimens.callSelfTileInset)
                    .size(MsgrDimens.callSelfTileWidth, MsgrDimens.callSelfTileHeight)
                    .testTag(CallTags.SELF_TILE),
            )
        }
    }
}

/** "Mara" or "Mara · speaking" (the artboard's "Ines · speaking"). */
@Composable
private fun remoteLabel(state: CallUiState): String {
    val name = ConversationFormat.firstName(state.peerName)
    return if (state.remoteSpeaking) name + stringResource(R.string.call_label_separator) + speaking() else name
}

/** "Camera off", "muted", "speaking" — whichever apply to this device, joined like the artboard's "Jonas · muted". */
@Composable
private fun selfLabel(state: CallUiState): String {
    val parts =
        listOfNotNull(
            stringResource(R.string.call_camera_off_label).takeUnless { state.cameraOn },
            stringResource(R.string.call_muted_label).takeIf { state.muted },
            speaking().takeIf { state.localSpeaking && !state.muted },
        )
    return parts.joinToString(stringResource(R.string.call_label_separator))
}

@Composable
private fun speaking(): String = stringResource(R.string.call_speaking_label)

// detekt LongParameterList: each value is one visual property of the artboard's tile.
@Suppress("LongParameterList")
@Composable
private fun Tile(
    initials: String,
    speaking: Boolean,
    label: String,
    video: (@Composable () -> Unit)?,
    background: Color,
    initialsColor: Color,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(MsgrDimens.callTileCorner)
    val border = if (speaking) MsgrDimens.callSpeakingBorder else 0.dp
    Box(
        modifier =
        modifier
            .clip(shape)
            .background(if (speaking) MsgrColors.avatarTile else background)
            .border(border, if (speaking) MsgrColors.accent else Color.Transparent, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            style = MsgrTypography.callInitials,
            color = if (speaking) MsgrColors.accent else initialsColor,
        )
        video?.let { Box(Modifier.fillMaxSize()) { it() } }
        if (label.isNotEmpty()) LabelChip(label)
    }
}

/** The artboard's label chip: 24dp, the call background at 70 %, 10dp from the tile's bottom-left corner. */
@Composable
private fun BoxScope.LabelChip(label: String) {
    Box(
        modifier =
        Modifier
            .align(Alignment.BottomStart)
            .padding(MsgrDimens.callLabelInset)
            .height(MsgrDimens.callLabelHeight)
            .clip(RoundedCornerShape(MsgrDimens.callLabelCorner))
            .background(MsgrColors.callLabelChip)
            .padding(horizontal = MsgrDimens.callLabelPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.caption, color = MsgrColors.text, maxLines = 1)
    }
}
