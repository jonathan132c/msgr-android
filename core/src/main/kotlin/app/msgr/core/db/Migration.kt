package app.msgr.core.db

/**
 * One forward-only schema step. [version] is the number recorded in schema_version once [apply] has committed;
 * versions start at 1 and must be contiguous, so a lost migration is caught before any database is touched.
 */
class Migration(
    val version: Int,
    val apply: (SqlExecutor) -> Unit,
) {
    /** The zero-padded name the migration is known by in errors and docs ("0001"). */
    val label: String get() = label(version)

    override fun toString(): String = "Migration($label)"

    /** Shared formatting for migration numbers. */
    companion object {
        /** Formats [version] the way migrations are named: four digits, zero-padded. */
        fun label(version: Int): String = "%04d".format(version)
    }
}
