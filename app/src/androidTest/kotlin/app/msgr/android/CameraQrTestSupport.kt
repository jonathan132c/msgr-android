package app.msgr.android

import android.os.SystemClock
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import app.msgr.android.ui.camera.CameraQrLookups
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.SafetyScan
import app.msgr.core.devices.LinkResult
import app.msgr.core.groups.GroupLinks
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.safety.SafetyNumbers
import app.msgr.core.username.UsernameRules
import org.junit.rules.ExternalResource
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.ecc.ECKeyPair
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

// MSGR-31.13-ANDROID: the QR chip's instrumented suites. Codes reach the camera as fixture frames through
// FakeCameraSession.showQr; what a chip looks up or does off the screen goes through CameraQrLookups, answered here.

/** The four msgr codes AC1 names, and AC3's web URL, as the text a QR code would carry. */
object QrFixtures {
    private val base = BuildConfig.MSGR_PUBLIC_BASE_URL

    /** A desktop link code (MSGR-7.2's grammar) for a fresh new-device key. */
    fun desktopLink(): String {
        val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ECKeyPair.generate().publicKey.serialize())
        return "msgr://link?address=abc123&key=$key"
    }

    val usernameLink: String get() = UsernameRules.link(base, USERNAME)
    val groupInvite: String get() = GroupLinks.shareUrl(base, GROUP_LINK)

    /** A safety-number code between two fresh accounts. */
    fun safetyNumber(): String {
        val self = IdentityKeyPair.generate().publicKey
        val mara = IdentityKeyPair.generate().publicKey
        return SafetyNumbers.compute(SELF, self, ConversationFixture.MARA_ACI, mara).qrPayload
    }

    const val WEB = "https://example.com/x"
    const val USERNAME = "mara.42"
    const val GROUP_LINK = "tenants1"
    const val CONTACT = "Mara Okafor"
    private const val SELF = "0b000000-0000-4000-8000-00000000000b"
}

/**
 * Answers [CameraQrLookups] for one test and restores production after. [answering]: Mara Okafor for the username,
 * Mara's conversation "mara" for the lookup, a match for any safety number, a linked device and a joined group. Not
 * [answering] (AC3): every seam fails, so a call would show — and every call, by name, is recorded in [calls] either
 * way. The invite's group name is NOT answered: it stays production's (none — an invite carries only a link id), so the
 * group chip under test is the shipped "Join group".
 */
class CameraQrLookupsRule(
    private val answering: Boolean = true,
) : ExternalResource() {
    val calls: MutableList<String> = CopyOnWriteArrayList()

    override fun before() {
        CameraQrLookups.contactName = { _, name -> record("contactName $name", QrFixtures.CONTACT) }
        CameraQrLookups.openUsername = { _, name -> record("openUsername $name", "mara") }
        CameraQrLookups.joinGroup = { _, id -> record("joinGroup $id", GroupOutcome.Joined("group-1", pending = true)) }
        CameraQrLookups.matchSafetyNumber = { _, _ ->
            record("matchSafetyNumber", SafetyScan.Match(QrFixtures.CONTACT)) ?: SafetyScan.Unreadable
        }
        CameraQrLookups.link = { _, _, name -> record("link $name", LinkResult.Linked) }
    }

    private fun <T> record(
        call: String,
        answer: T,
    ): T? {
        calls += call
        return answer.takeIf { answering }
    }

    override fun after() = CameraQrLookups.reset()
}

/** The QR chip whose label is exactly [label] (a msgr code's chip is one merged button node). */
fun qrChip(label: String): SemanticsMatcher = hasTestTag(CameraTags.QR_CHIP) and hasText(label)

/** A polite live region, as the chip is when it appears. */
val politeLiveRegion: SemanticsMatcher =
    SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

/** Waits (bounded) for [matcher] and returns how long after [since] (uptime ms) it was first found. */
fun ComposeTestRule.awaitNodeSince(
    matcher: SemanticsMatcher,
    since: Long,
): Long {
    awaitNode(matcher)
    return SystemClock.uptimeMillis() - since
}
