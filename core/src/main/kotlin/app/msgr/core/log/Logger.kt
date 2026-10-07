package app.msgr.core.log

/**
 * The only logging API in msgr: it takes a short event NAME, never a message string, so there is no parameter
 * through which a phone number, key or message body could reach a log.
 *
 * Deliberately has no `message: String` overload — adding one would reopen exactly the leak this shape closes.
 * [tag] and [event] must be compile-time constants describing what happened (e.g. "registration",
 * "prekey_refresh_failed"), never data. :app implements it over android.util.Log in debug and as a no-op in
 * release; detekt forbids android.util.Log, println and System.out everywhere else.
 */
interface Logger {
    /** Records that [event] happened in [tag]. */
    fun info(tag: String, event: String)

    /** Records that [event] in [tag] was unexpected but recoverable. */
    fun warn(tag: String, event: String)

    /**
     * Records that [event] in [tag] failed with [throwable]. Implementations log the throwable's TYPE only —
     * exception messages can carry data.
     */
    fun error(tag: String, event: String, throwable: Throwable)
}
