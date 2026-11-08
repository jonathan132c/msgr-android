package app.msgr.android.ui.safety

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.messaging.PeerSafetyNumber
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.contact.rememberContact
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.safety.SafetyNumbers
import app.msgr.core.safety.ScanResult
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/**
 * "Verify safety number" for conversation [conversationId]'s peer (MSGR-2.6-ANDROID), over the messaging runtime and
 * msgr.db, always under [SecureWindow]: the digits and QR code identify both accounts' keys.
 *
 * A scan only ever shows a result — match or mismatch — and NEVER changes the verified flag; only the "Mark as
 * verified" switch does, and it names the key the number was computed from, so a key that changed under the screen is
 * refused rather than marked. [scanner] is the viewfinder slot: production passes the CameraX + ML Kit
 * [SafetyNumberScanner] bound to [lifecycleOwner]; tests pass one that hands payloads to its callback.
 */
@Composable
fun SafetyNumberRoute(
    conversationId: String,
    onBack: () -> Unit,
    lifecycleOwner: LifecycleOwner,
    scanner: @Composable (onScanned: (String) -> Unit) -> Unit = { SafetyNumberScanner(lifecycleOwner, it) },
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("safety_runtime_failed") { Messaging.get(context) }
    }
    val dao = rememberConversationDao()
    val conversation by remember(dao, conversationId) {
        dao?.conversation(conversationId) ?: emptyFlow()
    }.collectAsState(initial = null)
    val peer = conversation?.peerAci
    // MSGR-18.4-ANDROID: the nickname line names the profile name (else username) the nickname replaces.
    val contact = rememberContact(peer)
    // Bumped after the switch writes, so the number and flag are re-read from the store.
    var version by remember(conversationId) { mutableIntStateOf(0) }
    // Loading until the read finishes, then the number or Unavailable (MSGR-11.23-ANDROID): no key on record and a
    // still-running computation no longer both render blank. A re-read keeps the last value until it lands.
    val verifiedRow = conversation?.verified
    val load by produceState<SafetyNumberLoad>(SafetyNumberLoad.Loading, runtime, peer, version, verifiedRow) {
        val ready = runtime
        if (ready != null && peer != null) {
            value =
                Messaging.guarded("safety_number_failed") { ready.safetyNumber(peer) }
                    ?.let(SafetyNumberLoad::Ready) ?: SafetyNumberLoad.Unavailable
        }
    }
    val info = (load as? SafetyNumberLoad.Ready)?.info
    var scan by remember(conversationId) { mutableStateOf(ScanState.Idle) }
    val scope = rememberCoroutineScope()
    val back = onBack

    val actions =
        object : SafetyNumberActions {
            override fun onBack() = back()

            override fun onScan() {
                if (info != null) scan = ScanState.Scanning
            }

            override fun onCancelScan() {
                if (scan == ScanState.Scanning) scan = ScanState.Idle
            }

            override fun onVerifiedChange(verified: Boolean) {
                val ready = runtime
                val aci = peer
                val key = info?.peerKey
                if (ready == null || aci == null || key == null) return
                scope.launch {
                    Messaging.guarded("set_verified_failed") { ready.setVerified(aci, key, verified) }
                    version++
                }
            }
        }
    SafetyNumberScreen(
        state =
        SafetyNumberUiState(
            title = conversation?.let(ChatListFormat::displayTitle).orEmpty(),
            groups = info?.number?.groups.orEmpty(),
            qrPayload = info?.number?.qrPayload,
            verified = info?.verified == true,
            scan = scan,
            availability =
            when (load) {
                SafetyNumberLoad.Loading -> SafetyNumberAvailability.Loading
                SafetyNumberLoad.Unavailable -> SafetyNumberAvailability.Unavailable
                is SafetyNumberLoad.Ready -> SafetyNumberAvailability.Ready
            },
            nickname = contact?.nickname,
            nicknamedName = contact?.nicknameIdentityName,
        ),
        actions = actions,
        scanner = {
            scanner { text ->
                // Only the first code read counts; the viewfinder closes on the result. Never touches verified.
                val number = info?.number
                if (scan == ScanState.Scanning && number != null) {
                    val match = SafetyNumbers.compare(number, text) == ScanResult.Match
                    scan = if (match) ScanState.Match else ScanState.Mismatch
                }
            }
        },
    )
}

/** The route's read of the peer's safety number: still running, none to show, or [Ready] with it. */
private sealed interface SafetyNumberLoad {
    data object Loading : SafetyNumberLoad

    data object Unavailable : SafetyNumberLoad

    /** Not a data class: [PeerSafetyNumber] already redacts its toString, and equality by identity is enough. */
    class Ready(
        val info: PeerSafetyNumber,
    ) : SafetyNumberLoad
}
