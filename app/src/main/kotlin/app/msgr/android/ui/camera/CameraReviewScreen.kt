package app.msgr.android.ui.camera

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.CaptureSendResult
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.chatlist.openConversationDao
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.nav.rememberStoriesOn
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.CameraDestination
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.camera.SendTarget
import app.msgr.core.camera.SheetNote
import app.msgr.core.groups.AddMembersRules
import app.msgr.core.profile.ContactProfile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Review and send (MSGR-31.19-ANDROID; replaces MSGR-31.3's placeholder): capture [captureId] decrypted from the
 * capture cache over a "Send to" sheet. Always FLAG_SECURE. Retake discards the capture and returns to the camera
 * ([onRetake]) without asking. System Back and a swipe down on the capture ask "Discard photo?" ("Discard video?" for
 * a clip) once: Discard deletes the capture and calls [onDiscarded], Keep editing (or Back again) dismisses it. Send
 * keeps the review up, Send disabled with a progress ring, until every chat's row exists, then calls [onSent]; a
 * failed send stays here with an error line and the capture kept. The encrypted file is deleted as it is discarded
 * or once its send is done. A shown photo gets the edit tools, a clip only Add text (MSGR-31.22/23): the edit list is
 * non-destructive, lives only as long as this capture's screen, and is flattened by the send, once, before the
 * metadata strip; a swipe down never asks to discard while a tool is on.
 *
 * [destination] (MSGR-31.21-ANDROID) is where the camera was opened from. The chat list's and Stories' camera show the
 * "Send to" sheet, Stories' with My story picked ([SendSheetRules.preselected], MSGR-31.11-ANDROID); a
 * conversation's camera has no sheet: Send goes to that conversation only ([CameraDirectSendBar]), through the same
 * sender, strip and edit code, and [onSent] / [onDiscarded] return to it.
 */
// detekt LongParameterList: the capture, its three exits, its destination and the three test seams (dispatcher,
// sender, HD default). LongMethod: it wires one capture's loads, state, sender and slots in one composition
// (MSGR-11.259's photoEdited took it to the 60-line limit).
@Suppress("LongParameterList", "LongMethod")
@Composable
fun CameraReviewRoute(
    captureId: String,
    onRetake: () -> Unit,
    onDiscarded: () -> Unit,
    onSent: () -> Unit,
    destination: CameraDestination = CameraDestination.ChatList,
    io: CoroutineDispatcher = Dispatchers.IO,
    sender: CaptureSender = productionCaptureSender(LocalContext.current.applicationContext),
    hdDefault: suspend () -> Boolean = productionHdDefault(LocalContext.current.applicationContext),
) {
    SecureWindow()
    CameraStatusBarIcons()
    val context = LocalContext.current.applicationContext
    val store = remember(context) { CaptureStore(context) }
    // Bumped when a failed send had already flattened the edits into the stored capture: the preview is read again.
    var reloads by remember(captureId) { mutableIntStateOf(0) }
    val photo by produceState<ReviewPhoto>(ReviewPhoto.Loading, captureId, reloads) {
        value = withContext(io) { loadCapture(store, captureId) }
    }
    val state = remember(captureId) { CameraSendState(preselected = SendSheetRules.preselected(destination)) }
    // MSGR-31.22-ANDROID: one edit list per capture, so a Retake, a Discard or a new capture starts empty.
    // MSGR-31.9-ANDROID: Send waits while Blur faces' detection is on its way, so no photo leaves with faces unblurred.
    val editState =
        remember(captureId) { CameraEditState { state.sending }.also { e -> state.holdWhile { e.detecting } } }
    val style = CameraStyle(rememberMotionEnabled(), LocalIndication.current)
    // MSGR-31.7-ANDROID: HD starts as the stored server default for EACH capture; a tap changes only this send.
    SeedHdDefault(state, hdDefault)
    var attempt by remember(captureId) { mutableIntStateOf(0) }
    // MSGR-31.21-ANDROID: a conversation's camera reads only that chat; the sheet's targets and the Stories switch are
    // read for the sheet alone (the chat list's and Stories' camera).
    val conversation = destination as? CameraDestination.Conversation
    val direct = conversation?.let { rememberDirectChat(it.id, attempt) { attempt++ } }
    // My story is offered only once the stored Stories switch reads on: never while it is unread (null) or off.
    val storyOffered = conversation == null && rememberStoriesOn() == true
    val load =
        if (conversation == null) rememberSendTargets(attempt) else SendTargetsLoad(targets = null, failed = false)
    val targets = load.targets?.filter { it != SendTarget.MyStory || storyOffered }
    var asking by remember(captureId) { mutableStateOf(false) }
    // A capture is deleted as it is discarded, on [io] (CaptureStore is blocking file I/O) and on a process-lived
    // scope, so leaving the screen cannot cancel the unlink.
    val discard = { CaptureDiscards.scope.launch(io) { store.delete(captureId) } }
    // While a send runs the capture is being read: nothing leaves the screen (Back, Retake, the drag) until it answers.
    BackHandler(enabled = !asking && !state.sending) { asking = true }
    // A second Back while the question shows is Keep editing, even when it reaches the activity rather than the dialog.
    BackHandler(enabled = asking) { asking = false }
    BackHandler(enabled = state.sending) { }
    CameraReviewScreen(
        photo = photo,
        targets = targets,
        state = state,
        storyWhileLoading = storyOffered,
        loadFailed = load.failed,
        onRetryLoad = { attempt++ },
        direct = direct,
        onRetake = {
            discard()
            onRetake()
        },
        onSend = { plan, caption ->
            sender.send(captureId, plan, caption, editState.edits) { result ->
                state.settle(result, editState, onSent) { reloads++ }
            }
        },
        // A drag with a tool on draws or crops: only an idle capture asks to discard on a swipe down.
        onAskDiscard = { if (!state.sending && editState.tool == EditTool.None && !editState.blurOn) asking = true },
        tools = { CameraReviewTools(photo, editState, !state.sending, style) },
        editor = { image -> CameraEditOverlay(image, editState, !state.sending, style) },
        video = { m -> key(reloads) { CameraReviewVideoEdits(captureId, store, editState, !state.sending, m, io) } },
        photoEdited = !editState.edits.isEmpty,
    )
    if (asking) {
        CameraDiscardDialog(
            prompt = SendSheetRules.discardPrompt(isVideo = photo == ReviewPhoto.Video),
            onDiscard = {
                asking = false
                discard()
                onDiscarded()
            },
            onKeepEditing = { asking = false },
        )
    }
}

/**
 * The stateless review (CameraSend.dc.html): the capture fills the screen above a 330dp "Send to" sheet with 24dp
 * bottom corners; Retake and the edit toolbar's slot on its top row; the caption field, the View once toggle (a photo
 * only; MSGR-31.20) and the HD toggle (a photo or a clip; MSGR-31.7) in a row 12dp above the sheet. [targets] is
 * every row the sheet can offer (null while they load), [state] what is typed and picked, [onSend] gets the plan
 * and caption of a tap on an enabled Send, [onAskDiscard] a swipe down on the capture, [editor] (MSGR-31.22-ANDROID)
 * the edit overlay over a shown photo, [photoEdited] (the photo's description names the edits once one exists) and
 * [video] draws a clip.
 * While [targets] is null the sheet offers My story only when [storyWhileLoading] (the Stories switch read on), and
 * [loadFailed] replaces the loading line with a failure and a Try again that calls [onRetryLoad]. The camera side
 * is always dark like the camera; the sheet follows the theme.
 *
 * With [direct] (MSGR-31.21-ANDROID, a capture taken from inside one conversation) there is no sheet: the capture area
 * ends at the top of [CameraDirectSendBar], which holds just Send, and the options row stays 12dp above that bar; the
 * top row, the edit tools, the caption, View once, HD and the discard question are the same. A tap on Send hands
 * [onSend] the plan for that conversation only ([CameraSendState.beginTo]). [targets] and the sheet's load state are
 * unused then.
 */
// detekt LongParameterList: the capture, the sheet's rows, load state and state, four actions and the two slots.
@Suppress("LongParameterList")
@Composable
fun CameraReviewScreen(
    photo: ReviewPhoto,
    targets: List<SendTarget>?,
    state: CameraSendState,
    onRetake: () -> Unit,
    onSend: (CaptureSendPlan, String?) -> Unit,
    onAskDiscard: () -> Unit = {},
    storyWhileLoading: Boolean = false,
    loadFailed: Boolean = false,
    onRetryLoad: () -> Unit = {},
    tools: @Composable RowScope.() -> Unit = {},
    options: @Composable RowScope.() -> Unit = {},
    editor: (@Composable BoxScope.(ImageBitmap) -> Unit)? = null,
    video: @Composable (Modifier) -> Unit = {},
    direct: DirectSend? = null,
    photoEdited: Boolean = false,
) {
    val caption = { state.caption.trim().takeIf { it.isNotEmpty() } }
    val parts = CameraReviewParts(onRetake, onAskDiscard, tools, options, editor, video, photoEdited)
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(CameraDimens.background)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding()
            .testTag(CameraTags.REVIEW),
    ) {
        if (direct == null) {
            ReviewBody(photo, state, parts, Modifier.fillMaxSize(), CameraSendDimens.sheetHeight)
            val note =
                when (SendSheetRules.note(state.viewOnce)) {
                    SheetNote.ViewOnceNoStories -> R.string.camera_send_note_view_once
                    SheetNote.LocationRemoved -> R.string.camera_send_note
                }
            CameraSendSheet(
                rows = SheetRows(targets, storyWhileLoading, loadFailed, onRetryLoad),
                state = state,
                note = stringResource(note),
                onSend = { plan -> onSend(plan, caption()) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                ReviewBody(photo, state, parts, Modifier.weight(1f), bottomInset = 0.dp)
                CameraDirectSendBar(
                    state = state,
                    direct = direct,
                    onSend = { row -> state.beginTo(row)?.let { plan -> onSend(plan, caption()) } },
                )
            }
        }
    }
}

/** The review's slots and exits, bundled so the sheet and conversation layouts hand the same ones to [ReviewBody]. */
@Suppress("LongParameterList") // the screen's own slots and exits, one field each, plus whether the photo is edited
private class CameraReviewParts(
    val onRetake: () -> Unit,
    val onAskDiscard: () -> Unit,
    val tools: @Composable RowScope.() -> Unit,
    val options: @Composable RowScope.() -> Unit,
    val editor: (@Composable BoxScope.(ImageBitmap) -> Unit)?,
    val video: @Composable (Modifier) -> Unit,
    val photoEdited: Boolean,
)

/**
 * Everything above the send panel: the capture (ending [bottomInset] above the bottom of [modifier]'s box), the top
 * row and the options row 12dp above that bottom. With the sheet, [bottomInset] is its 330dp; in conversation mode the
 * box itself already ends at the bar's top.
 */
@Composable
private fun ReviewBody(
    photo: ReviewPhoto,
    state: CameraSendState,
    p: CameraReviewParts,
    modifier: Modifier,
    bottomInset: Dp,
) {
    val style = CameraStyle(rememberMotionEnabled(), LocalIndication.current)
    Box(modifier = modifier) {
        CaptureArea(photo, style, p, Modifier.padding(bottom = bottomInset))
        CameraSendTopRow(style, retakeEnabled = !state.sending, onRetake = p.onRetake, tools = p.tools)
        // View once is for photos only: the wire has view-once photos, so a clip (or no capture shown) has no toggle.
        val shown = photo is ReviewPhoto.Shown
        val offered = Offered(viewOnce = shown, hd = shown || photo == ReviewPhoto.Video)
        val above = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset)
        OptionsRow(state, style, offered, p.options, above)
    }
}

/**
 * The capture above the sheet: `inset:0 0 330px 0`, bottom corners 24dp, a swipe down asks to discard. [modifier] pads
 * its bottom by the 330dp sheet's height, or by nothing in conversation mode (its box already ends at the Send bar).
 */
@Composable
private fun CaptureArea(
    photo: ReviewPhoto,
    style: CameraStyle,
    p: CameraReviewParts,
    modifier: Modifier,
) {
    val editor = p.editor
    val video = p.video
    val threshold = with(LocalDensity.current) { CameraSendDimens.dismissDrag.toPx() }
    val ask by rememberUpdatedState(p.onAskDiscard)
    val bottomRadius = CameraSendDimens.captureBottomRadius
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .then(modifier)
            .clip(RoundedCornerShape(bottomStart = bottomRadius, bottomEnd = bottomRadius))
            .pointerInput(threshold) {
                var travelled = 0f
                detectVerticalDragGestures(
                    onDragStart = { travelled = 0f },
                    onDragEnd = { if (travelled > threshold) ask() },
                    onDragCancel = { travelled = 0f },
                ) { _, delta -> travelled += delta }
            }.testTag(CameraTags.REVIEW_CAPTURE),
    ) {
        when (photo) {
            is ReviewPhoto.Shown -> {
                // MSGR-11.259-ANDROID: the photo's ONE accessible node, named for what it shows (the edit overlay over
                // it has none): "Photo with edits" once an edit exists, "Your photo" otherwise.
                Image(
                    bitmap = photo.image,
                    contentDescription =
                    stringResource(if (p.photoEdited) R.string.camera_edit_canvas else R.string.camera_review_photo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().testTag(CameraTags.REVIEW_IMAGE),
                )
                // MSGR-31.22-ANDROID: the edit overlay draws over the plain image once an edit exists or a tool is on.
                editor?.invoke(this, photo.image)
            }
            ReviewPhoto.Video -> video(Modifier.fillMaxSize())
            ReviewPhoto.Failed ->
                Text(
                    text = stringResource(R.string.camera_review_failed),
                    style = CameraDimens.modeStyle,
                    color = CameraDimens.ink,
                    modifier = Modifier.align(Alignment.Center).testTag(CameraTags.REVIEW_FAILED),
                )
            ReviewPhoto.Loading -> ReviewLoading(style, Modifier.align(Alignment.Center))
        }
    }
}

/**
 * `left:12px;right:12px;bottom:342px;gap:8px` (12dp above the 330dp sheet): the "Add a message…" field (44dp,
 * radius 22, rgba(0,0,0,.45), 15sp) for the optional caption, then the View once toggle (a photo only, MSGR-31.20),
 * then the HD toggle (a photo or a clip, MSGR-31.7), then [options]. [modifier] carries the sheet's height as bottom
 * padding (nothing in conversation mode, where the row's box already ends at the Send bar), so the row is always 12dp
 * above what is below.
 */
@Composable
private fun OptionsRow(
    state: CameraSendState,
    style: CameraStyle,
    offered: Offered,
    options: @Composable RowScope.() -> Unit,
    modifier: Modifier,
) {
    val hint = stringResource(R.string.camera_send_message_hint)
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = CameraSendDimens.optionsSide)
            .padding(bottom = CameraSendDimens.optionsAboveSheet),
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.optionsGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = state.caption,
            onValueChange = { if (!state.sending) state.caption = it.take(CameraSendState.MAX_CAPTION_CHARS) },
            textStyle = CameraSendDimens.fieldStyle.copy(color = CameraSendDimens.fieldInk),
            singleLine = true,
            cursorBrush = SolidColor(CameraSendDimens.fieldInk),
            keyboardOptions =
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            modifier =
            Modifier
                .weight(1f)
                .height(CameraSendDimens.fieldHeight)
                .background(CameraSendDimens.fieldBackground, RoundedCornerShape(CameraSendDimens.fieldRadius))
                .semantics { contentDescription = hint }
                .testTag(CameraTags.MESSAGE_FIELD),
            decorationBox = { field ->
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = CameraSendDimens.fieldPadding),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (state.caption.isEmpty()) {
                        Text(hint, style = CameraSendDimens.fieldStyle, color = CameraSendDimens.fieldHint)
                    }
                    field()
                }
            },
        )
        if (offered.viewOnce) {
            CameraViewOnceToggle(
                on = state.viewOnce,
                enabled = !state.sending,
                style = style,
                onToggle = state::toggleViewOnce,
            )
        }
        if (offered.hd) {
            CameraHdToggle(on = state.hd, enabled = !state.sending, style = style, onToggle = state::toggleHd)
        }
        options()
    }
}

/** Which option toggles the capture offers: View once for a photo only, HD for a photo or a clip. */
private class Offered(
    val viewOnce: Boolean,
    val hd: Boolean,
)

/**
 * While the capture decrypts (MSGR-11.221): an announced white progress indicator instead of a blank black screen.
 * With motion off it is a still arc rather than a spinning one — it still says "working", without animating.
 */
@Composable
private fun ReviewLoading(
    style: CameraStyle,
    modifier: Modifier,
) {
    val description = stringResource(R.string.camera_review_loading)
    val tagged =
        modifier
            .semantics { contentDescription = description }
            .testTag(CameraTags.REVIEW_LOADING)
    if (style.motion) {
        CircularProgressIndicator(modifier = tagged, color = CameraDimens.ink)
    } else {
        CircularProgressIndicator(
            progress = { CameraDimens.REVIEW_LOADING_STILL_ARC },
            modifier = tagged,
            color = CameraDimens.ink,
        )
    }
}

/**
 * Every row the Send to sheet can offer, from msgr.db (the conversations, read live), the account's own aci and the
 * contacts MSGR-2.8's discovery recorded — [SendSheetRules.targets] decides which and in what order. Targets are null
 * until all three are read; a contact is a person this account has no chat with (the rules drop the rest). When
 * msgr.db or the messaging runtime cannot be opened the load is [SendTargetsLoad.failed] (never "loading" for good);
 * a new [attempt] opens both again.
 */
@Composable
private fun rememberSendTargets(attempt: Int): SendTargetsLoad {
    val context = LocalContext.current.applicationContext
    val opened by produceState<Opened<ConversationDao>>(Opened.Loading, context, attempt) {
        value = Opened.Loading
        value = openConversationDao(context, "camera_send_db_open_failed")?.let { Opened.Ready(it) } ?: Opened.Failed
    }
    val dao = (opened as? Opened.Ready)?.value
    val conversations by remember(dao) { dao?.conversations ?: emptyFlow() }.collectAsState(initial = null)
    val self by produceState<Opened<String>>(Opened.Loading, context, attempt) {
        value = Opened.Loading
        value =
            Messaging.guarded("camera_send_runtime_failed") { Messaging.get(context)?.selfAci }
                ?.let { Opened.Ready(it) } ?: Opened.Failed
    }
    val contacts by produceState<List<ContactProfile>?>(null, context, attempt) {
        val runtime = Messaging.guarded("camera_send_contacts_failed") { Messaging.get(context) }
        value = runtime?.db?.profiles?.contactsAsync().orEmpty()
    }
    // A group's active roster size, for its "Group · N members" line; empty (plain "Group") until read or on failure.
    val groupSizes by produceState<Map<String, Int>>(emptyMap(), context, attempt) {
        val runtime = Messaging.guarded("camera_send_runtime_failed") { Messaging.get(context) }
        value =
            Messaging.guarded("camera_send_groups_failed") {
                runtime?.let { withContext(MsgrDb.dispatcher) { it.db.groups.groups() } }
                    ?.associate { record -> record.id to record.activeMembers.size }
            }.orEmpty()
    }
    val unnamed = stringResource(R.string.add_members_unnamed)
    val rows = conversations
    val aci = (self as? Opened.Ready)?.value
    return when {
        opened == Opened.Failed || self == Opened.Failed -> SendTargetsLoad(targets = null, failed = true)
        rows == null || aci == null -> SendTargetsLoad(targets = null, failed = false)
        else -> {
            val blocked = rows.filter { it.blocked }.mapNotNull { it.peerAci }.toSet()
            val candidates = AddMembersRules.contactCandidates(contacts.orEmpty(), blocked, aci, unnamed)
            SendTargetsLoad(SendSheetRules.targets(rows, candidates, aci, groupSizes), failed = false)
        }
    }
}

/** The sheet's rows: [targets] once read (null before); [failed] when msgr.db or the runtime did not open. */
private data class SendTargetsLoad(
    val targets: List<SendTarget>?,
    val failed: Boolean,
)

/** One open the sheet waits on: still [Loading], [Ready] with its value, or [Failed]. */
internal sealed interface Opened<out T> {
    data object Loading : Opened<Nothing>

    data class Ready<T>(val value: T) : Opened<T>

    data object Failed : Opened<Nothing>
}

/** The production sender: the messaging runtime's own scope runs the strip, the fan-out and the story post. */
internal fun productionCaptureSender(context: Context) = CaptureSender { id, plan, caption, edits, done ->
    CaptureDiscards.scope.launch {
        val runtime = Messaging.guarded("camera_send_runtime_failed") { Messaging.get(context) }
        if (runtime == null) {
            val refused = CaptureSendResult(CaptureSendOutcome.Failed, editsCommitted = false)
            withContext(Dispatchers.Main) { done(refused) }
        } else {
            runtime.attachments.sendCapture(id, plan, caption, edits, runtime.storyPublishing, onDone = done)
        }
    }
}

/** Where a discarded capture's delete runs: alive as long as the process, so a popped review cannot cancel it. */
private object CaptureDiscards {
    val scope = CoroutineScope(SupervisorJob())
}
