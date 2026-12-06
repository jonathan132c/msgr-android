package app.msgr.core.camera

import app.msgr.core.devices.ProvisioningQr
import app.msgr.core.devices.ProvisioningQrResult
import app.msgr.core.devices.ProvisioningTarget
import app.msgr.core.groups.GroupLinks
import app.msgr.core.safety.SafetyNumbers
import app.msgr.core.username.UsernameLinks

/** What one QR code read by the chat-list camera is (MSGR-31.13-ANDROID). Never prints the payload. */
sealed interface QrPayload {
    /** A desktop link code (MSGR-7.2's `msgr://link?address&key`); linking still needs the confirm sheet. */
    class DesktopLink(
        val target: ProvisioningTarget,
    ) : QrPayload {
        override fun toString(): String = "DesktopLink"
    }

    /** A username share link (MSGR-3.9's `<base>/u/<nickname.NN>`) naming canonical [username]. */
    class UsernameLink(
        val username: String,
    ) : QrPayload {
        override fun toString(): String = "UsernameLink"
    }

    /** A group invite link (MSGR-6.2's `<base>/g/<id>` or `msgr://g/<id>`) with invite [linkId]. */
    class GroupInvite(
        val linkId: String,
    ) : QrPayload {
        override fun toString(): String = "GroupInvite"
    }

    /** A safety-number code (MSGR-2.6's Base64 scannable fingerprint), compared only once the chip is tapped. */
    class SafetyNumberCode(
        val payload: String,
    ) : QrPayload {
        override fun toString(): String = "SafetyNumberCode"
    }

    /** Any other text: shown with Copy only — never opened, followed or fetched. */
    class Other(
        val text: String,
    ) : QrPayload {
        override fun toString(): String = "Other"
    }
}

/**
 * Classifies a decoded QR code's text with the EXISTING parsers only — no new format — in the order iOS (MSGR-31.12)
 * uses: desktop link code, safety-number code, group invite, username link; anything else is [QrPayload.Other]. Pure
 * and never throwing: classifying a code opens, follows, fetches and logs nothing.
 */
object QrClassification {
    /** [text] read under [publicBase] (MSGR_PUBLIC_BASE_URL, the host of shareable username and invite links). */
    // detekt ReturnCount: one early return per parser, in precedence order; the first that reads the text wins.
    @Suppress("ReturnCount")
    fun classify(
        text: String,
        publicBase: String,
    ): QrPayload {
        val link = ProvisioningQr.parse(text)
        if (link is ProvisioningQrResult.Parsed) return QrPayload.DesktopLink(link.target)
        if (SafetyNumbers.isScannablePayload(text)) return QrPayload.SafetyNumberCode(text.trim())
        GroupLinks.linkId(text.trim(), publicBase)?.let { return QrPayload.GroupInvite(it) }
        UsernameLinks.username(text, publicBase)?.let { return QrPayload.UsernameLink(it) }
        return QrPayload.Other(text)
    }
}
