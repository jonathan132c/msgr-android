package app.msgr.android.ui.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.exifinterface.media.ExifInterface
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.chatlist.openConversationDao
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.nav.rememberStoriesOn
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.CameraSendDimens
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
import java.io.ByteArrayInputStream

/**
 * Review and send (MSGR-31.19-ANDROID; replaces MSGR-31.3's placeholder): capture [captureId] decrypted from the
 * capture cache over a "Send to" sheet. Always FLAG_SECURE. Retake discards the capture and returns to the camera
 * ([onRetake]) without asking. System Back and a swipe down on the capture ask "Discard photo?" ("Discard video?" for
 * a clip) once: Discard deletes the capture and calls [onDiscarded], Keep editing (or Back again) dismisses it. Send
 * keeps the review up, Send disabled with a progress ring, until every chat's row exists, then calls [onSent]; a
 * failed send stays here with an error line and the capture kept. The encrypted file is deleted as it is discarded
 * or once its send is done.
 */
// detekt LongParameterList: the capture, its three exits and the three test seams (dispatcher, sender, HD default).
@Suppress("LongParameterList")
@Composable
fun CameraReviewRoute(
    captureId: String,
    onRetake: () -> Unit,
    onDiscarded: () -> Unit,
    onSent: () -> Unit,
    io: CoroutineDispatcher = Dispatchers.IO,
    sender: CaptureSender = productionCaptureSender(LocalContext.current.applicationContext),
    hdDefault: suspend () -> Boolean = productionHdDefault(LocalContext.current.applicationContext),
) {
    SecureWindow()
    CameraStatusBarIcons()
    val context = LocalContext.current.applicationContext
    val store = remember(context) { CaptureStore(context) }
    val photo by produceState<ReviewPhoto>(ReviewPhoto.Loading, captureId) {
        value = withContext(io) { loadCapture(store, captureId) }
    }
    val state = remember(captureId) { CameraSendState() }
    // MSGR-31.7-ANDROID: HD starts as the stored server default for EACH capture; a tap changes only this send.
    SeedHdDefault(state, hdDefault)
    // My story is offered only once the stored Stories switch reads on: never while it is unread (null) or off.
    val storyOffered = rememberStoriesOn() == true
    var attempt by remember(captureId) { mutableIntStateOf(0) }
    val load = rememberSendTargets(attempt)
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
        onRetake = {
            discard()
            onRetake()
        },
        onSend = { plan, caption ->
            sender.send(captureId, plan, caption) { outcome ->
                when (outcome) {
                    CaptureSendOutcome.Enqueued -> onSent()
                    CaptureSendOutcome.TooLarge -> state.failed(CameraSendProblem.TooLarge)
                    CaptureSendOutcome.Failed -> state.failed(CameraSendProblem.Failed)
                }
            }
        },
        onAskDiscard = { if (!state.sending) asking = true },
        video = { modifier -> CameraReviewVideo(captureId, store, modifier, io) },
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
 * and caption of a tap on an enabled Send, [onAskDiscard] a swipe down on the capture and [video] draws a clip.
 * While [targets] is null the sheet offers My story only when [storyWhileLoading] (the Stories switch read on), and
 * [loadFailed] replaces the loading line with a failure and a Try again that calls [onRetryLoad]. The camera side
 * is always dark like the camera; the sheet follows the theme.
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
    video: @Composable (Modifier) -> Unit = {},
) {
    val style = CameraStyle(rememberMotionEnabled(), LocalIndication.current)
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(CameraDimens.background)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding()
            .testTag(CameraTags.REVIEW),
    ) {
        CaptureArea(photo, style, onAskDiscard, video)
        CameraSendTopRow(style, retakeEnabled = !state.sending, onRetake = onRetake, tools = tools)
        // View once is for photos only: the wire has view-once photos, so a clip (or no capture shown) has no toggle.
        val shown = photo is ReviewPhoto.Shown
        val offered = Offered(viewOnce = shown, hd = shown || photo == ReviewPhoto.Video)
        OptionsRow(state, style, offered, options, Modifier.align(Alignment.BottomCenter))
        val note =
            when (SendSheetRules.note(state.viewOnce)) {
                SheetNote.ViewOnceNoStories -> R.string.camera_send_note_view_once
                SheetNote.LocationRemoved -> R.string.camera_send_note
            }
        CameraSendSheet(
            rows = SheetRows(targets, storyWhileLoading, loadFailed, onRetryLoad),
            state = state,
            note = stringResource(note),
            onSend = { plan -> onSend(plan, state.caption.trim().takeIf { it.isNotEmpty() }) },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** The capture above the sheet: `inset:0 0 330px 0`, bottom corners 24dp, a swipe down asks to discard. */
@Composable
private fun CaptureArea(
    photo: ReviewPhoto,
    style: CameraStyle,
    onAskDiscard: () -> Unit,
    video: @Composable (Modifier) -> Unit,
) {
    val threshold = with(LocalDensity.current) { CameraSendDimens.dismissDrag.toPx() }
    val ask by rememberUpdatedState(onAskDiscard)
    val bottomRadius = CameraSendDimens.captureBottomRadius
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .padding(bottom = CameraSendDimens.sheetHeight)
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
            is ReviewPhoto.Shown ->
                Image(
                    bitmap = photo.image,
                    contentDescription = stringResource(R.string.camera_review_photo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().testTag(CameraTags.REVIEW_IMAGE),
                )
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
 * then the HD toggle (a photo or a clip, MSGR-31.7), then [options].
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
            .padding(bottom = CameraSendDimens.sheetHeight + CameraSendDimens.optionsAboveSheet),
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
private sealed interface Opened<out T> {
    data object Loading : Opened<Nothing>

    data class Ready<T>(val value: T) : Opened<T>

    data object Failed : Opened<Nothing>
}

/** The production sender: the messaging runtime's own scope runs the strip, the fan-out and the story post. */
internal fun productionCaptureSender(context: Context): CaptureSender = CaptureSender { id, plan, caption, done ->
    CaptureDiscards.scope.launch {
        val runtime = Messaging.guarded("camera_send_runtime_failed") { Messaging.get(context) }
        if (runtime == null) {
            withContext(Dispatchers.Main) { done(CaptureSendOutcome.Failed) }
        } else {
            runtime.attachments.sendCapture(id, plan, caption, runtime.storyPublishing, onDone = done)
        }
    }
}

/** Where a discarded capture's delete runs: alive as long as the process, so a popped review cannot cancel it. */
private object CaptureDiscards {
    val scope = CoroutineScope(SupervisorJob())
}

/** Decrypts and decodes capture [id] off the main thread; any failure is the Failed state, logged as an event. */
private fun loadCapture(
    store: CaptureStore,
    id: String,
): ReviewPhoto = try {
    if (store.isVideo(id)) {
        ReviewPhoto.Video
    } else {
        decodeCapture(store.read(id))?.let { ReviewPhoto.Shown(it.asImageBitmap()) } ?: ReviewPhoto.Failed
    }
} catch (
    // detekt TooGenericExceptionCaught: a missing file, a decrypt failure (GeneralSecurityException inside IOException)
    // or a bad id all show the same "could not be opened".
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "capture_review_failed", e)
    ReviewPhoto.Failed
}

/**
 * The capture's JPEG decoded at most [maxEdge] pixels on its long side and turned upright by its EXIF orientation;
 * null when the bytes are not an image.
 */
internal fun decodeCapture(
    bytes: ByteArray,
    maxEdge: Int = MAX_EDGE,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val decoded =
        bounds
            .takeIf { it.outWidth > 0 && it.outHeight > 0 }
            ?.let { captureSampleSize(it.outWidth, it.outHeight, maxEdge) }
            ?.let { sample -> BitmapFactory.Options().apply { inSampleSize = sample } }
            ?.let { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            ?: return null
    val degrees = ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees
    val turn = Matrix().apply { postRotate(degrees.toFloat()) }
    return if (degrees == 0) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, turn, true)
}

/** The power-of-two sample that brings a [width] x [height] image to at most [maxEdge] on its long side. */
internal fun captureSampleSize(
    width: Int,
    height: Int,
    maxEdge: Int,
): Int {
    var sample = 1
    while (maxOf(width, height) / sample > maxEdge) sample *= 2
    return sample
}

private const val LOG_TAG = "msgr.camera"
private const val MAX_EDGE = 2048
