package co.abaye.mailtice.data

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import co.abaye.mailtice.db.MailDatabase
import co.abaye.mailtice.platform.Platform
import co.abaye.mailtice.platform.joinPath
import java.io.File
import java.util.Properties

/** How long a connection waits for another one's write lock before SQLITE_BUSY. */
private const val BUSY_TIMEOUT_MS = 30_000

private fun databasePath(): String = joinPath(Platform.appDir(), DATABASE_NAME)

internal actual fun createSqlDriver(): SqlDriver =
    // The schema argument creates the tables on first run and migrates by user_version afterwards.
    JdbcSqliteDriver("jdbc:sqlite:${databasePath()}", connectionProperties(), MailDatabase.Schema)

/** What every connection to the database is opened with. */
internal fun connectionProperties(): Properties = Properties().apply {
    // sqlite-jdbc reads these as connection pragmas.
    put("foreign_keys", "true")
    put("journal_mode", "WAL")
    // The driver opens a connection per thread, so the sync rounds of several accounts, the UI
    // and the scheduled-send loop all compete for the one write lock. sqlite-jdbc gives up after
    // 3 seconds by default (SQLITE_BUSY), which a big round or prune on a large mailbox outlasts.
    put("busy_timeout", BUSY_TIMEOUT_MS.toString())
    // Take the write lock when the transaction begins: a deferred one that reads first and then
    // finds another connection has written meanwhile fails at once, without waiting at all.
    put("transaction_mode", "IMMEDIATE")
}

internal actual fun databaseFiles(): List<String> = databasePath().let { listOf(it, "$it-wal", "$it-shm") }

internal actual fun fileSize(path: String): Long = File(path).takeIf { it.isFile }?.length() ?: 0L
