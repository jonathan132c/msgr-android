package app.msgr.core.settings

import kotlinx.coroutines.flow.Flow

/**
 * The key/value store [Settings] reads and writes (MSGR-3.8-ANDROID): msgr.db's settings table in :app, an in-memory
 * map in JVM tests. A seam so the typed defaults and parsing rules stay in :core and unit-test without a device.
 */
interface SettingsStorage {
    /** Every stored row as key to value, re-emitted after each [put]; a key that was never written is absent. */
    val values: Flow<Map<String, String?>>

    /** Stores [value] under [key], replacing any earlier value. */
    suspend fun put(
        key: String,
        value: String,
    )
}
