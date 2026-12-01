package co.abaye.mailtice

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import co.abaye.mailtice.data.MailRepository
import co.abaye.mailtice.data.connectionProperties
import co.abaye.mailtice.db.MailDatabase
import co.abaye.mailtice.dev.DemoMailProvider
import co.abaye.mailtice.domain.Account
import co.abaye.mailtice.domain.Folder
import co.abaye.mailtice.domain.FolderRole
import co.abaye.mailtice.domain.ProviderKind
import co.abaye.mailtice.provider.MailProvider
import co.abaye.mailtice.provider.RemoteFolder
import co.abaye.mailtice.provider.SyncBatch
import co.abaye.mailtice.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.sqlite.SQLiteErrorCode
import org.sqlite.SQLiteException
import java.io.File
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertTrue

/** A database that is briefly locked must cost a round, never the sync loop itself. */
class LockedDatabaseTest {
    private val account = Account("acc", ProviderKind.Gmail, "a@example.com", retentionDays = 30)

    /** Answers every query with SQLITE_BUSY while [locked] is set. */
    private class LockingDriver(private val inner: SqlDriver) : SqlDriver by inner {
        val locked = AtomicBoolean(false)
        val refused = AtomicInteger()

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            if (locked.get()) {
                refused.incrementAndGet()
                throw SQLiteException("[SQLITE_BUSY] The database file is locked (database is locked)", SQLiteErrorCode.SQLITE_BUSY)
            }
            return inner.executeQuery(identifier, sql, mapper, parameters, binders)
        }
    }

    private class CountingServer : MailProvider by DemoMailProvider() {
        val rounds = AtomicInteger()
        override suspend fun listFolders(account: Account) = listOf(RemoteFolder("INBOX", "Inbox", FolderRole.Inbox))
        override suspend fun sync(account: Account, folders: List<Folder>, sinceMillis: Long?, knownIds: Set<String>): SyncBatch {
            rounds.incrementAndGet()
            return SyncBatch()
        }
    }

    @Test
    fun theLoopSyncsAgainAfterTheDatabaseWasLocked() {
        val driver = LockingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { MailDatabase.Schema.create(it) })
        val repo = MailRepository(driver, Dispatchers.Unconfined)
        repo.addAccount(account)
        val server = CountingServer()
        val engine = SyncEngine(repo, providers = { server })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // Locked before the loop's first look at the account.
            driver.locked.set(true)
            engine.reconcile(scope, listOf(account), 60, smart = false)
            waitFor { driver.refused.get() > 0 }
            driver.locked.set(false)
            // "Sync now" ends the wait after the failed round; a loop that ended never syncs again.
            waitFor {
                engine.refreshNow()
                server.rounds.get() > 0
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aWriterWaitsForTheLockInsteadOfFailing() {
        val file = File.createTempFile("mailtice-lock", ".db").apply { delete() }
        val url = "jdbc:sqlite:${file.absolutePath}"
        try {
            DriverManager.getConnection(url, connectionProperties()).use { it.createStatement().execute("CREATE TABLE t (x INTEGER)") }
            val holding = CountDownLatch(1)
            // Another connection holds the write lock for longer than sqlite-jdbc's default 3 seconds.
            val holder = thread {
                DriverManager.getConnection(url, connectionProperties()).use { c ->
                    c.autoCommit = false
                    c.createStatement().execute("INSERT INTO t VALUES (1)")
                    holding.countDown()
                    Thread.sleep(4_000)
                    c.commit()
                }
            }
            assertTrue(holding.await(10, TimeUnit.SECONDS))
            DriverManager.getConnection(url, connectionProperties()).use { c ->
                c.autoCommit = false
                c.createStatement().execute("INSERT INTO t VALUES (2)")
                c.commit()
            }
            holder.join()
        } finally {
            listOf("", "-wal", "-shm").forEach { File(file.absolutePath + it).delete() }
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue(System.currentTimeMillis() < deadline, "timed out")
            Thread.sleep(20)
        }
    }
}
