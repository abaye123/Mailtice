package co.abaye.mailtice

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import co.abaye.mailtice.data.MailRepository
import co.abaye.mailtice.db.MailDatabase
import co.abaye.mailtice.dev.DemoMailProvider
import co.abaye.mailtice.domain.Account
import co.abaye.mailtice.domain.AccountStatus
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An account whose rounds stop finishing, without failing, must not look fine. */
class StalledSyncTest {
    private val account = Account("acc", ProviderKind.Gmail, "a@example.com", retentionDays = 30)

    private class Server(private val hang: Boolean) : MailProvider by DemoMailProvider() {
        val rounds = AtomicInteger()
        override suspend fun listFolders(account: Account) = listOf(RemoteFolder("INBOX", "Inbox", FolderRole.Inbox))
        override suspend fun sync(account: Account, folders: List<Folder>, sinceMillis: Long?, knownIds: Set<String>): SyncBatch {
            rounds.incrementAndGet()
            if (hang) awaitCancellation()
            return SyncBatch()
        }
    }

    private fun engine(server: Server): SyncEngine {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { MailDatabase.Schema.create(it) }
        val repo = MailRepository(driver, Dispatchers.Unconfined)
        repo.addAccount(account)
        return SyncEngine(repo, providers = { server }).apply {
            staleAfterMs = 300
            watchEveryMs = 100
        }
    }

    @Test
    fun aRoundThatNeverEndsIsShownAsStalled() {
        val engine = engine(Server(hang = true))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            engine.reconcile(scope, listOf(account), 60, smart = false)
            waitFor { engine.statuses.value["acc"] == AccountStatus.Stalled }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anAccountWaitingForItsNextRoundIsWokenNotFlagged() {
        val server = Server(hang = false)
        val engine = engine(server)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // Rounds a minute apart, far over the shortened stale time: what a computer back from sleep looks like.
            engine.reconcile(scope, listOf(account), 60, smart = false)
            waitFor { server.rounds.get() >= 3 }
            assertEquals(AccountStatus.Ok, engine.statuses.value["acc"])
        } finally {
            scope.cancel()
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
