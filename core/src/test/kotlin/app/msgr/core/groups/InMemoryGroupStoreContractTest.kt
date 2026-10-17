package app.msgr.core.groups

import app.msgr.core.messaging.InMemoryMessageStore

/** The group-store contract against the in-memory store, on the JVM (MSGR-6.2-ANDROID, unit half). */
class InMemoryGroupStoreContractTest : GroupStoreContractTest() {
    override fun newStores(): Stores {
        val messages = InMemoryMessageStore()
        return Stores(InMemoryGroupStore(messages), messages)
    }
}
