package app.msgr.core.messaging

/**
 * Builds a 1:1 session with one of this account's OWN other devices and sends it nothing (MSGR-6.17-ANDROID): a group
 * send must address every own linked device, yet an own device gets no sender-key distribution, so a 409/410 naming
 * one only needs the session — never [ContentSender.send] to the own aci, which would post a sentSync batch.
 * [MessageSender] is the real one.
 */
fun interface OwnDeviceSessions {
    /**
     * GET /keys/{[ownAci]}/{[deviceId]} and a session from the served bundle, which must carry this device's own
     * identity key (every linked device shares it). Null on success, else why not.
     */
    fun establish(
        ownAci: String,
        deviceId: Int,
    ): SendFailure?
}
