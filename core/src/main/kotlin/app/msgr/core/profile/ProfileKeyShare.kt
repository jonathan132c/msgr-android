package app.msgr.core.profile

/**
 * How the Outbox shares this account's profile key (MSGR-2.8-ANDROID): the key rides inside the first content
 * document sent to each contact, and is marked shared only once that send succeeded — so a failed or retried first
 * message still carries it.
 */
interface ProfileKeyShare {
    /** The key to put in the next document to [peerAci], or null when they already have it. */
    fun keyFor(peerAci: String): ProfileKey?

    /** A document carrying the key reached [peerAci]'s devices. */
    fun shared(peerAci: String)
}

/** [ProfileKeyShare] over the [ProfileStore]'s key_shared flag. */
class StoreProfileKeyShare(
    private val store: ProfileStore,
) : ProfileKeyShare {
    override fun keyFor(peerAci: String): ProfileKey? {
        val needed = store.needsKeyShare(peerAci)
        return if (needed) store.selfProfileKey() else null
    }

    override fun shared(peerAci: String) = store.markKeyShared(peerAci)
}
