package app.msgr.core.db

/**
 * Applies numbered [Migration]s forward-only and records each in a schema_version table. Pure JVM over the
 * [SqlExecutor] seam so its refusal rules are unit-tested without a device.
 *
 * It refuses to open — throwing [SchemaMigrationException] BEFORE touching the database — when the migration list
 * has a gap or a duplicate (a lost or doubled migration would leave the schema silently different from the code's
 * expectation), and when the database is already ahead of the code (forward-only: there is no downgrade).
 */
class SchemaMigrator(
    migrations: List<Migration>,
) {
    private val ordered = migrations.sortedBy { it.version }

    /** The version a fully migrated database ends at. */
    val latestVersion: Int get() = ordered.lastOrNull()?.version ?: 0

    init {
        validate(ordered)
    }

    /** Brings [db] up to [latestVersion]; each migration commits in its own transaction. Returns the final version. */
    fun migrate(db: SqlExecutor): Int {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS schema_version (version INTEGER PRIMARY KEY, applied_at INTEGER NOT NULL)",
        )
        val current = db.queryLong("SELECT MAX(version) FROM schema_version")?.toInt() ?: 0
        if (current > latestVersion) {
            throw SchemaMigrationException(
                "database is at schema ${Migration.label(current)} but this build only knows up to " +
                    "${Migration.label(latestVersion)}; migrations are forward-only",
            )
        }
        ordered.filter { it.version > current }.forEach { migration ->
            db.inTransaction {
                migration.apply(db)
                db.execSQL(
                    "INSERT INTO schema_version (version, applied_at) VALUES (?, ?)",
                    arrayOf<Any?>(migration.version, System.currentTimeMillis()),
                )
            }
        }
        return latestVersion
    }

    private companion object {
        fun validate(ordered: List<Migration>) {
            problem(ordered.map { it.version })?.let { throw SchemaMigrationException(it) }
        }

        /** Why [versions] (sorted) cannot be applied, or null when they are 0001..N with no gap or duplicate. */
        fun problem(versions: List<Int>): String? {
            val duplicates = versions.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            val nonPositive = versions.filter { it < 1 }
            val missing = (1..(versions.lastOrNull() ?: 0)).filterNot { it in versions }
            return when {
                duplicates.isNotEmpty() ->
                    "duplicate schema migration(s) ${labels(duplicates)}; refusing to open"
                nonPositive.isNotEmpty() ->
                    "schema migrations start at 0001, got ${labels(nonPositive)}; refusing to open"
                missing.isNotEmpty() ->
                    "schema migration gap: missing ${labels(missing)} (present: ${labels(versions)}); refusing to open"
                else -> null
            }
        }

        fun labels(versions: Collection<Int>): String = versions.joinToString { Migration.label(it) }
    }
}

/** The migrator refused to run; the message names the offending migration numbers (never any data). */
class SchemaMigrationException(
    message: String,
) : IllegalStateException(message)
