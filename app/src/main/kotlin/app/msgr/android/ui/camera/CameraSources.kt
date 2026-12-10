package app.msgr.android.ui.camera

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.msgr.android.R

/** The same camera and library choices from the chat list and Stories. */
@Composable
internal fun CameraSources(
    onCamera: (() -> Unit)?,
    onPhotos: (() -> Unit)?,
    anchor: @Composable ((() -> Unit)?) -> Unit,
) {
    if (onCamera == null || onPhotos == null) {
        anchor(onCamera ?: onPhotos)
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        anchor { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.story_media_camera)) }, onClick = {
                open = false
                onCamera()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.story_media_photos)) }, onClick = {
                open = false
                onPhotos()
            })
        }
    }
}
