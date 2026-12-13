package app.msgr.core.config

/** Where the last fetched HD default is kept between launches (:app backs it with local settings). */
interface HdDefaultCache {
    /** The stored default, or null when none was ever stored. */
    fun read(): Boolean?

    /** Stores [value] as the default for the next launch. */
    fun write(value: Boolean)
}

/**
 * The review screen's HD default (MSGR-31.7-ANDROID), pure :core so every case — config on, off, failing, cached — is
 * JVM-tested. [refresh] runs at launch: a good reply is stored and returned; ANY failure (no answer, 401, another
 * status, a reply outside the contract) leaves the stored value alone and answers it, else off. [current] is the
 * stored value without a request, what each review screen starts from. A tap on the toggle is that send's own state
 * and never reaches this class, so the next capture starts from the default again.
 */
class HdDefaults(
    private val client: ConfigClient,
    private val cache: HdDefaultCache,
) {
    /** One GET /config; the default now in force. Blocking: off the main thread. */
    fun refresh(): Boolean {
        val fetched = (client.fetch() as? ConfigResult.Success)?.media?.hdDefault
        if (fetched != null) cache.write(fetched)
        return resolve(fetched, cache.read())
    }

    /** The stored default, else off; no request. */
    fun current(): Boolean = resolve(null, cache.read())

    /** The default rule. */
    companion object {
        /**
         * The ONE default rule: the value just fetched, else the one cached from an earlier launch, else off. It lives
         * here, in :core, so it is JVM-testable.
         */
        fun resolve(
            fetched: Boolean?,
            cached: Boolean?,
        ): Boolean = fetched ?: cached ?: false
    }
}
