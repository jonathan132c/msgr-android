package app.msgr.android.ui.stories

import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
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
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.StoryClipDuration
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.messaging.StoryMediaInput
import app.msgr.android.messaging.source
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupRecord
import app.msgr.core.stories.Audience
import app.msgr.core.stories.SendToRow
import app.msgr.core.stories.StoryAudience
import app.msgr.core.stories.StoryComposeTab
import app.msgr.core.stories.StoryDraft
import app.msgr.core.stories.StoryLinkError
import app.msgr.core.stories.StoryList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * New story (MSGR-23.8-ANDROID, design/msgr/StoryCompose.dc.html), opened on [tab] — or, with [captureId], on that
 * encrypted capture, preloaded into Photo or Video. Always under [SecureWindow]: a draft story is as private as a chat.
 * The values live in [StoryComposeState]; Post goes through its one door to StoryPublishing, so a double tap posts once
 * and a failed post keeps everything for a retry. A posted story calls [onPosted]; Cancel or Back with content asks
 * "Discard this story?" first, without content [onClose] at once. "New custom list" shows the picker over this screen,
 * so what was typed is still here when it is saved or left.
 */
// detekt LongMethod: one route whose pickers, post and discard share the state they close over, like AddMembersContent.
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun StoryComposeRoute(
    tab: StoryComposeTab,
    captureId: String?,
    onClose: () -> Unit,
    onPosted: () -> Unit,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // A capture's tab needs a disk stat: resolved on io, never during composition on the main thread.
    val start = rememberStartTab(tab, captureId, io) ?: return
    val state = remember(captureId) { StoryComposeState(start, captureId?.let { StoryMediaInput.Capture(it) }) }
    var confirmingDiscard by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val data = rememberStoryComposeData()
    val photo by rememberPhotoPreview(state.photo, io)

    val photoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) state.pickPhoto(StoryMediaInput.Library(uri))
        }
    val videoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch {
                    val duration = withContext(io) { StoryClipDuration.durationMs(context, uri) }
                    state.pickVideo(StoryMediaInput.Library(uri), duration)
                }
            }
        }
    val pickPhoto = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val pickVideo = { videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
    LaunchedEffect(captureId) {
        if (captureId == null && state.tab == StoryComposeTab.Photo) pickPhoto()
    }

    val dropCapture: () -> Unit = {
        (state.media as? StoryMediaInput.Capture)?.let { capture ->
            scope.launch { withContext(io) { CaptureStore(context).delete(capture.id) } }
        }
    }
    val leave: () -> Unit = {
        if (state.asksBeforeLeaving) confirmingDiscard = true else onClose()
    }
    val post: () -> Unit = {
        if (state.beginPost()) {
            val draft = draftOf(state)
            val media = state.media
            val audience = state.audience
            val caption = state.caption
            // Main.immediate: the post resumes from IO, and onPosted navigates (NavController is main-thread only).
            scope.launch(Dispatchers.Main.immediate) {
                val sent =
                    Messaging.guarded("story_compose_post_failed") {
                        val publishing = Messaging.get(context)?.storyPublishing ?: return@guarded false
                        if (draft != null) {
                            publishing.post(draft, audience)
                        } else {
                            publishing.post(checkNotNull(media), audience, caption, null)
                        }
                    } == true
                state.endPost(sent)
                if (sent) {
                    (media as? StoryMediaInput.Capture)?.let { withContext(io) { CaptureStore(context).delete(it.id) } }
                    onPosted()
                }
            }
        }
    }
    val discard: () -> Unit = {
        confirmingDiscard = false
        dropCapture()
        onClose()
    }

    if (picking) {
        BackHandler { picking = false }
        StoryListPickerRoute(
            conversations = data.conversations,
            selfAci = data.selfAci,
            onSave = { list ->
                val dao = data.runtime?.db?.storyLists
                val saved = Messaging.guarded("story_list_save_failed") { dao?.saveAsync(list) }
                if (saved != null) {
                    state.selectAudience(Audience.CustomList(list.id))
                    picking = false
                }
            },
            onBack = { picking = false },
        )
        return
    }
    // Posting holds the screen: Back neither leaves nor discards while the story is on its way out.
    BackHandler(enabled = !confirmingDiscard) { if (!state.posting) leave() }
    StoryComposeScreen(
        ui = storyComposeUi(state, photo, data.rows(), confirmingDiscard),
        actions =
        object : StoryComposeActions {
            override fun onCancel() {
                if (!state.posting) leave()
            }

            override fun onDiscard() = discard()

            override fun onKeepEditing() {
                confirmingDiscard = false
            }

            override fun onTab(tab: StoryComposeTab) {
                state.selectTab(tab)
                if (tab == StoryComposeTab.Photo && state.photo == null) pickPhoto()
                if (tab == StoryComposeTab.Video && state.video == null) pickVideo()
            }

            override fun onText(text: String) = state.editText(text)

            override fun onFont() = state.cycleFont()

            override fun onSetLink(input: String): StoryLinkError? = state.setLink(input)

            override fun onRemoveLink() = state.clearLink()

            override fun onSwatch(hex: String) = state.selectSwatch(hex)

            override fun onCaption(caption: String) = state.editCaption(caption)

            override fun onPickMedia() {
                if (state.tab == StoryComposeTab.Photo) pickPhoto() else pickVideo()
            }

            override fun onAudience(audience: Audience) = state.selectAudience(audience)

            override fun onNewList() {
                picking = true
            }

            override fun onPost() {
                post()
            }
        },
        videoPreview = { state.video?.let { StoryComposeVideo(it, Modifier.fillMaxSize()) } },
    )
}

/** What the screen reads from msgr.db: the runtime, the conversations, the custom lists and the groups. */
private class StoryComposeData(
    val runtime: MessagingRuntime?,
    val conversations: List<ConversationRow>,
    val lists: List<StoryList>,
    val groups: List<GroupRecord>,
) {
    val selfAci: String get() = runtime?.selfAci.orEmpty()

    /** The Send to card's rows from what msgr.db holds now. */
    fun rows(): List<SendToRow> = StoryAudience.rows(lists, groups, conversations, selfAci)
}

@Composable
private fun rememberStoryComposeData(): StoryComposeData {
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("story_compose_runtime_failed") { Messaging.get(context) }
    }
    val dao = rememberConversationDao()
    val conversations by remember(dao) { dao?.conversations ?: emptyFlow() }.collectAsState(initial = emptyList())
    val lists by remember(runtime) { runtime?.db?.storyLists?.changes ?: emptyFlow() }
        .collectAsState(initial = emptyList())
    // Re-read only after a group write: a conversation write (an incoming preview) changes no group record.
    val groups by produceState(emptyList<GroupRecord>(), runtime) {
        val ready = runtime ?: return@produceState
        Messaging.guarded("story_compose_groups_failed") { ready.db.groups.observeAll().collect { value = it } }
    }
    return StoryComposeData(runtime, conversations, lists, groups)
}

/** What the screen draws for [state]: its values, the decoded [photo] and the Send to [rows]. */
internal fun storyComposeUi(
    state: StoryComposeState,
    photo: ImageBitmap?,
    rows: List<SendToRow>,
    confirmingDiscard: Boolean = false,
) = StoryComposeUi(
    tab = state.tab,
    text = state.text,
    swatchHex = state.swatchHex,
    font = state.font,
    link = state.link,
    photo = photo,
    hasMedia = state.media != null,
    caption = state.caption,
    rows = rows,
    selected = state.audience,
    posting = state.posting,
    failed = state.failed,
    videoTooLong = state.videoTooLong,
    canPost = state.canPost,
    confirmingDiscard = confirmingDiscard,
)

/** The text draft a Text-tab post sends; null on the Photo and Video tabs, which send their picked media. */
private fun draftOf(state: StoryComposeState): StoryDraft.Text? = if (state.tab == StoryComposeTab.Text) {
    StoryDraft.Text(state.text, state.swatchHex, state.font, state.link)
} else {
    null
}

/** The tab the screen opens on: [tab], or for [captureId] the tab its media belongs to — null until that is read. */
@Composable
private fun rememberStartTab(
    tab: StoryComposeTab,
    captureId: String?,
    io: CoroutineDispatcher,
): StoryComposeTab? {
    val context = LocalContext.current.applicationContext
    val resolved by produceState(if (captureId == null) tab else null, tab, captureId) {
        if (captureId != null) value = withContext(io) { captureTab(context, StoryMediaInput.Capture(captureId)) }
    }
    return resolved
}

/** A capture opens on the tab its media belongs to. Reads the disk: call off the main thread. */
private fun captureTab(
    context: Context,
    capture: StoryMediaInput.Capture,
): StoryComposeTab = if (CaptureStore(context).isVideo(capture.id)) StoryComposeTab.Video else StoryComposeTab.Photo

/** The picked photo as the canvas shows it: the upright, metadata-free re-encode that is uploaded, sampled down. */
@Composable
private fun rememberPhotoPreview(
    input: StoryMediaInput?,
    io: CoroutineDispatcher,
): State<ImageBitmap?> {
    val context = LocalContext.current.applicationContext
    return produceState<ImageBitmap?>(null, input) {
        value = input?.let { picked ->
            Messaging.guarded("story_compose_preview_failed") { withContext(io) { decodePreview(context, picked) } }
        }
    }
}

private fun decodePreview(
    context: Context,
    input: StoryMediaInput,
): ImageBitmap? {
    val source = input.source(context)
    val clean = ImageSanitizer.sanitize(source::open)
    val options = BitmapFactory.Options().apply { inSampleSize = PREVIEW_SAMPLE_SIZE }
    return clean.open().use { BitmapFactory.decodeStream(it, null, options) }?.asImageBitmap()
}

private const val PREVIEW_SAMPLE_SIZE = 2
