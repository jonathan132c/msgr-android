package app.msgr.android.ui.camera

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.msgr.android.BuildConfig
import app.msgr.android.R
import app.msgr.core.camera.QrClassification
import app.msgr.core.camera.QrPayload
import app.msgr.core.devices.LinkConfirmation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What a msgr code's chip opens over the camera (MSGR-31.13-ANDROID); each holds what it needs in memory only. */
sealed interface CameraQrSheet {
    /** A desktop link code's confirm sheet: nothing is sent until "Link this device". */
    class Link(
        val confirmation: LinkConfirmation,
    ) : CameraQrSheet

    /** A group invite's preview, named [name] when known. */
    class Group(
        val linkId: String,
        val name: String?,
    ) : CameraQrSheet

    /** A safety-number code's comparison with this device's chats. */
    class Safety(
        val payload: String,
    ) : CameraQrSheet
}

/**
 * The camera's QR state (MSGR-31.13-ANDROID): the [chip] for the code the analysis last read and the [sheet] a tap
 * opened. A new code is classified at once by :core's [QrClassification] (existing parsers only); a username or group
 * chip asks [CameraQrLookups] for a LOCAL name for at most [NAME_BUDGET_MS], so the chip shows within the 1 s the
 * ticket allows. The same code read again changes nothing. Any other code's text only ever reaches the chip and,
 * through Copy, the clipboard (marked sensitive): it is never opened, followed or fetched. Main thread only.
 */
internal class CameraQr(
    private val context: Context,
    private val scope: CoroutineScope,
    private val base: String = BuildConfig.MSGR_PUBLIC_BASE_URL,
) {
    var chip by mutableStateOf<CameraQrChip?>(null)
        private set
    var sheet by mutableStateOf<CameraQrSheet?>(null)
        private set
    private var lastText: String? = null
    private var naming: Job? = null
    private var opening: Job? = null

    /** A code the analysis read: a new chip for a new code. */
    fun onDecoded(text: String) {
        if (text == lastText) return
        lastText = text
        naming?.cancel()
        val payload = QrClassification.classify(text, base)
        val lookup =
            when (payload) {
                is QrPayload.UsernameLink -> CameraQrLookups.contactName to payload.username
                is QrPayload.GroupInvite -> CameraQrLookups.groupName to payload.linkId
                else -> null
            }
        if (lookup == null) {
            chip = CameraQrChip(payload)
            return
        }
        naming =
            scope.launch {
                val name = withTimeoutOrNull(NAME_BUDGET_MS) { lookup.first(context, lookup.second) }
                chip = CameraQrChip(payload, name)
            }
    }

    /** The lens changed (or the camera left): no chip until a code is read again. */
    fun clear() {
        naming?.cancel()
        lastText = null
        chip = null
    }

    /**
     * The chip was tapped: a desktop link opens its confirm sheet, a group invite its preview, a safety number its
     * comparison; a username link is looked up and [onOpenContact] gets its conversation, [onNotFound] when it is not.
     */
    fun tap(
        onOpenContact: (String) -> Unit,
        onNotFound: () -> Unit,
    ) {
        val current = chip ?: return
        when (val payload = current.payload) {
            is QrPayload.DesktopLink -> {
                val link = CameraQrLookups.link
                sheet = CameraQrSheet.Link(LinkConfirmation(payload.target) { t, name -> link(context, t, name) })
            }
            is QrPayload.GroupInvite -> sheet = CameraQrSheet.Group(payload.linkId, current.name)
            is QrPayload.SafetyNumberCode -> sheet = CameraQrSheet.Safety(payload.payload)
            is QrPayload.UsernameLink -> {
                if (opening?.isActive == true) return
                // The chip reads "Looking up <name>…" until the relay answers (a new code replaces it as usual).
                val looking = CameraQrChip(payload, current.name, looking = true)
                chip = looking
                opening =
                    scope.launch {
                        val id =
                            try {
                                CameraQrLookups.openUsername(context, payload.username)
                            } finally {
                                if (chip === looking) chip = current
                            }
                        if (id != null) onOpenContact(id) else onNotFound()
                    }
            }
            is QrPayload.Other -> Unit
        }
    }

    /** Copy on another code's chip: its text on the clipboard, marked sensitive, and nothing else. */
    fun copy() {
        val other = chip?.payload as? QrPayload.Other ?: return
        val clip = ClipData.newPlainText(context.getString(R.string.camera_qr_copy_label), other.text)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    }

    /** Back from a sheet to the camera. */
    fun closeSheet() {
        sheet = null
    }

    private companion object {
        /** How long a chip waits for a local name before it shows the fallback label. */
        const val NAME_BUDGET_MS = 400L

        /** ClipDescription.EXTRA_IS_SENSITIVE's value (API 33), as UsernameRoute uses it; older platforms ignore it. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
