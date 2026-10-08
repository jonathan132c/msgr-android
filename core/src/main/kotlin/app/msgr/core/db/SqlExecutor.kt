package app.msgr.core.db

/**
 * The slice of a SQL database the schema migrator needs. A seam rather than androidx's SupportSQLiteDatabase so the
 * migrator stays in :core and unit-tests on the JVM with a fake; :app adapts its SQLCipher database to it.
 */
interface SqlExecutor {
    /** Runs one statement that returns no rows (DDL, INSERT, UPDATE, PRAGMA with no result). */
    fun execSQL(
        sql: String,
        args: Array<out Any?> = emptyArray(),
    )

    /** The first column of the first row of [sql] as a Long, or null when there is no row or the value is NULL. */
    fun queryLong(sql: String): Long?

    /** Runs [block] in one transaction: committed when it returns, rolled back when it throws. */
    fun <T> inTransaction(block: () -> T): T
}
