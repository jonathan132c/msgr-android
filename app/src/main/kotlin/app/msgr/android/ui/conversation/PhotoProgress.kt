package app.msgr.android.ui.conversation

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

@Composable
internal fun PhotoProgress(
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    color: Color = MsgrColors.accent,
) {
    val description = stringResource(label)
    Box(
        modifier.clearAndSetSemantics {
            contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(MsgrDimens.photoProgressSize),
            color = color,
            strokeWidth = MsgrDimens.photoProgressStroke,
        )
    }
}

@Composable
internal fun PhotoLoadingTile(
    @StringRes label: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.size(MsgrDimens.photoLoadingTileSize)
            .background(MsgrColors.surface2, RoundedCornerShape(MsgrDimens.quoteCorner)),
        contentAlignment = Alignment.Center,
    ) {
        PhotoProgress(label)
    }
}

@Composable
internal fun PhotoProgressLabel(
    @StringRes label: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.pickerGap),
    ) {
        PhotoProgress(label)
        Text(
            stringResource(label),
            modifier = Modifier.clearAndSetSemantics {},
            style = MsgrTypography.meta,
            color = MsgrColors.text,
        )
    }
}
