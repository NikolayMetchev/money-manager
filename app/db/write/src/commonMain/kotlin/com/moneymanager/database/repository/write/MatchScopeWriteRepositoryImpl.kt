package com.moneymanager.database.repository.write

import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.repository.MatchScopeReadRepository
import com.moneymanager.domain.repository.write.MatchScopeWriteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

class MatchScopeWriteRepositoryImpl(
    database: MoneyManagerDatabaseWrapper,
    reader: MatchScopeReadRepository,
    private val coroutineContext: CoroutineContext = Dispatchers.Default,
) : MatchScopeWriteRepository,
    MatchScopeReadRepository by reader {
    private val queries = database.observationWriteQueries

    override suspend fun finishMatchSync(
        fingerprint: String,
        containerAccounts: Map<String, Set<AccountId>>,
        whole: Boolean,
        stillPending: Collection<ObservationId>,
    ) {
        withContext(coroutineContext) {
            queries.transaction {
                queries.clearPendingObservations()
                queries.clearPendingTransactions()
                stillPending.forEach { queries.markPendingObservation(it.id) }
                queries.setMatchFingerprint(fingerprint)
                if (whole) {
                    queries.deleteAllMatchedContainerAccounts()
                } else {
                    containerAccounts.keys.chunked(CONTAINERS_PER_DELETE).forEach { queries.deleteMatchedContainerAccounts(it) }
                }
                containerAccounts.forEach { [container, accounts] ->
                    accounts.forEach { queries.insertMatchedContainerAccount(container, it.id) }
                }
            }
        }
    }
}

/** Under SQLite's bound-parameter limit. */
private const val CONTAINERS_PER_DELETE = 500
