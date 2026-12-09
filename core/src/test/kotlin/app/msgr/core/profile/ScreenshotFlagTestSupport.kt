package app.msgr.core.profile

import app.msgr.core.log.Logger

/** A [Logger] that keeps every event name (MSGR-33.6-ANDROID's tests read them; no profile data is ever logged). */
internal class EventLog : Logger {
    val events = mutableListOf<String>()

    override fun info(
        tag: String,
        event: String,
    ) {
        events += event
    }

    override fun warn(
        tag: String,
        event: String,
    ) {
        events += event
    }

    override fun error(
        tag: String,
        event: String,
        throwable: Throwable,
    ) {
        events += event
    }
}

/** An [AvatarCache] that holds nothing: the flag tests publish no avatar. */
internal class NoAvatars : AvatarCache {
    override fun put(
        aci: String,
        jpeg: ByteArray,
    ): String = aci

    override fun delete(aci: String) = Unit

    override fun contains(aci: String): Boolean = false
}
