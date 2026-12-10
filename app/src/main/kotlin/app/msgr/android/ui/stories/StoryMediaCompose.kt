package app.msgr.android.ui.stories

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.StoryMediaInput
import app.msgr.android.messaging.source
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.storiesHorizontalPadding
import app.msgr.android.ui.theme.storyMediaPreviewHeight
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One preview and My story audience confirmation for a native picker result or an encrypted capture. */
@Composable
internal fun StoryMediaCompose(
    captureId: String?,
    onClose: () -> Unit,
    onPosted: () -> Unit,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var selection by remember(captureId) {
        val capture = captureId?.let { StoryMediaInput.Capture(it) }
        mutableStateOf<StoryMediaInput?>(capture)
    }
    var posting by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        selection = uri?.let { StoryMediaInput.Library(it) }
        if (uri == null) onClose()
    }
    LaunchedEffect(captureId) {
        if (captureId == null) {
            val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
            picker.launch(request)
        }
    }

    val preview by rememberStoryPreview(selection, io)
    BackHandler(enabled = posting) {}
    StoryMediaReview(
        preview,
        posting,
        failed,
        onClose,
    ) {
        val input = selection ?: return@StoryMediaReview
        failed = false
        posting = true
        scope.launch {
            val success = Messaging.guarded("story_media_post_failed") {
                Messaging.get(context)?.storyPublishing?.post(input)
            } == true
            posting = false
            failed = !success
            if (success) {
                if (captureId != null) withContext(io) { CaptureStore(context).delete(captureId) }
                onPosted()
            }
        }
    }
}

@Composable
private fun rememberStoryPreview(
    selection: StoryMediaInput?,
    io: CoroutineDispatcher,
): State<StoryMediaPreview?> {
    val context = LocalContext.current.applicationContext
    return produceState<StoryMediaPreview?>(null, selection) {
        val input = selection ?: return@produceState
        value = withContext(io) {
            Messaging.guarded("story_media_preview_failed") {
                val source = input.source(context)
                val image = if (source.contentType.startsWith("image/")) {
                    val options = BitmapFactory.Options().apply { inSampleSize = PREVIEW_SAMPLE_SIZE }
                    source.open().use { BitmapFactory.decodeStream(it, null, options) }
                } else {
                    null
                }
                StoryMediaPreview(source.contentType.startsWith("video/"), image?.asImageBitmap())
            }
        }
    }
}

@Composable
private fun StoryMediaReview(
    preview: StoryMediaPreview?,
    posting: Boolean,
    failed: Boolean,
    onClose: () -> Unit,
    onPost: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(MsgrColors.background).padding(MsgrDimens.storiesHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.storiesHorizontalPadding),
    ) {
        Row {
            TextButton(onClick = onClose, enabled = !posting) { Text(stringResource(R.string.story_media_cancel)) }
            Text(stringResource(R.string.story_media_send_to), style = MsgrTypography.display, color = MsgrColors.text)
        }
        preview?.image?.let {
            Image(it, stringResource(R.string.story_media_photo), Modifier.height(MsgrDimens.storyMediaPreviewHeight))
        }
        if (preview?.video == true) Text(stringResource(R.string.story_media_video), color = MsgrColors.text)
        Text(stringResource(R.string.stories_my_story), style = MsgrTypography.body, color = MsgrColors.text)
        val preparing = preview == null && !failed
        if (posting || preparing) CircularProgressIndicator()
        if (failed) Text(stringResource(R.string.story_media_post_failed), color = MsgrColors.text)
        Button(enabled = preview != null && !posting, onClick = onPost) {
            Text(stringResource(R.string.story_media_post))
        }
    }
}

private data class StoryMediaPreview(val video: Boolean, val image: ImageBitmap?)

private const val PREVIEW_SAMPLE_SIZE = 4
