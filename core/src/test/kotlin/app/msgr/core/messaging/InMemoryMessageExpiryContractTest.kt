package app.msgr.core.messaging

/** The disappearing-message store contract against the in-memory store, on the JVM (MSGR-5.2-ANDROID, unit half). */
class InMemoryMessageExpiryContractTest : MessageExpiryContractTest() {
    override fun newStore(defaultTimerSeconds: Int): MessageStore = InMemoryMessageStore { defaultTimerSeconds }
}
