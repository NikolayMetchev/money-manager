package com.moneymanager.test.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.DatabaseGraph
import com.moneymanager.di.createAppGraph
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.test.database.PAID_TIME
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.time.Instant

/**
 * Runs [block] with the graph of a new database, as the app wires it, on a clock that starts at [now]. Everything
 * reads and saves on the thread that asks, unless [dispatcher] says otherwise.
 */
suspend fun <T> withTestGraph(
    now: Instant = PAID_TIME.time,
    dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    folders: FolderSources = noDriveFolders(),
    block: suspend DatabaseGraph.(LedgerDatabase) -> T,
): T {
    val ledgers = testLedgers(dispatcher)
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    return try {
        ledgers.store.open(ledgers.location).use { ledger ->
            val app = createAppGraph(testAppParams(scope, ledgers.store, clock = TickingClock(now), folders = folders))
            app.createDatabaseGraph(DatabaseParams(ledger, scope, dispatcher = dispatcher)).block(ledger.database)
        }
    } finally {
        scope.cancel()
        ledgers.delete()
    }
}

/** The credentials file of the graph's database, made and left unlocked. */
suspend fun DatabaseGraph.unlockedVault(): CredentialVault =
    vault.also {
        it.bindToDatabase(ledger.location)
        it.create(checkNotNull(it.defaultPath()), "test password")
    }
