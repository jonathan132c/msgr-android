package app.msgr.core.screenshots

/** The screenshot-policy-store contract against the in-memory store, on the JVM (MSGR-33.9-ANDROID, unit half). */
class InMemoryScreenshotPolicyStoreContractTest : ScreenshotPolicyStoreContractTest() {
    override fun newStore(): ScreenshotPolicyStore = InMemoryScreenshotPolicyStore()
}
