package app.msgr.core.messaging

/** The secure-backup store contract against the in-memory store (MSGR-9.2-ANDROID). */
class InMemoryBackupRowStoreContractTest : BackupRowStoreContractTest() {
    override fun newStore(): MessageStore = InMemoryMessageStore()
}
