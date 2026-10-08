package app.msgr.core.db

/**
 * msgr.db's schema, one numbered [Migration] per change (MSGR-3.3-ANDROID). Append a new number to change the
 * schema; never edit a migration that has shipped — devices that already ran it will not run it again.
 */
object MsgrMigrations {
    /** 0001: the libsignal protocol stores (identities, sessions, pre-keys, sender keys) and key_meta. */
    val PROTOCOL_STORES =
        Migration(1) { db ->
            listOf(
                """CREATE TABLE identities (
                    address TEXT NOT NULL, device_id INTEGER NOT NULL, identity_key BLOB NOT NULL,
                    trusted INTEGER NOT NULL, first_seen_at INTEGER NOT NULL, PRIMARY KEY (address, device_id))""",
                """CREATE TABLE sessions (
                    address TEXT NOT NULL, device_id INTEGER NOT NULL, record BLOB NOT NULL,
                    PRIMARY KEY (address, device_id))""",
                "CREATE TABLE prekeys (key_id INTEGER PRIMARY KEY, record BLOB NOT NULL)",
                """CREATE TABLE signed_prekeys (
                    key_id INTEGER PRIMARY KEY, record BLOB NOT NULL, created_at INTEGER NOT NULL)""",
                """CREATE TABLE kyber_prekeys (
                    key_id INTEGER PRIMARY KEY, record BLOB NOT NULL, last_resort INTEGER NOT NULL DEFAULT 0,
                    used_at INTEGER)""",
                """CREATE TABLE sender_keys (
                    address TEXT NOT NULL, device_id INTEGER NOT NULL, distribution_id TEXT NOT NULL,
                    record BLOB NOT NULL, PRIMARY KEY (address, device_id, distribution_id))""",
                "CREATE TABLE key_meta (name TEXT PRIMARY KEY, value TEXT NOT NULL)",
            ).forEach { db.execSQL(it) }
        }

    /** Every migration, in order; what the app's database opens with. */
    val ALL: List<Migration> = listOf(PROTOCOL_STORES)
}
