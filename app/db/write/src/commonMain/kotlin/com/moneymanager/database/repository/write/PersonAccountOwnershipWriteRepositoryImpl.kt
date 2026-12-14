package com.moneymanager.database.repository.write

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.database.write.recordSource
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.EntityType
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.repository.PersonAccountOwnershipReadRepository
import com.moneymanager.domain.repository.write.NewOwnership
import com.moneymanager.domain.repository.write.PersonAccountOwnershipWriteRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PersonAccountOwnershipWriteRepositoryImpl(
    private val database: MoneyManagerDatabaseWrapper,
    private val deviceId: DeviceId,
    reader: PersonAccountOwnershipReadRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : PersonAccountOwnershipWriteRepository,
    PersonAccountOwnershipReadRepository by reader {
    private val personSelectQueries = database.personSelectQueries
    private val personWriteQueries = database.personWriteQueries
    private val accountWriteQueries = database.accountWriteQueries

    override suspend fun createOwnerships(ownerships: List<NewOwnership>): List<Long> =
        if (ownerships.isEmpty()) {
            emptyList()
        } else {
            withContext(dispatcher) {
                personWriteQueries.transactionWithResult {
                    ownerships.map { [personId, accountId, source] ->
                        personWriteQueries.ownershipInsert(
                            person_id = personId.id,
                            account_id = accountId.id,
                        )
                        val id = personWriteQueries.ownershipLastInsertRowId().awaitAsOne()
                        database.recordSource(deviceId, EntityType.PERSON_ACCOUNT_OWNERSHIP, id, 1L, source)
                        // A manual ownership change is a change to the account, so bump its revision and record
                        // it in the account audit trail (the ownership change is matched to that revision in the
                        // audit UI). Import/sample ownerships are part of bulk creation and don't bump.
                        if (source is Source.Manual) {
                            accountWriteQueries.bumpRevisionOnly(accountId.id)
                        }
                        id
                    }
                }
            }
        }

    override suspend fun deleteOwnership(id: Long): Unit =
        withContext(dispatcher) {
            personWriteQueries.transaction {
                // deleteOwnership is only reachable from manual account editing, so removing an owner is
                // a change to the account: bump its revision so it shows in the account audit trail.
                val accountId = personSelectQueries.ownershipSelectById(id).awaitAsOneOrNull()?.account_id
                personWriteQueries.ownershipDelete(id)
                accountId?.let { accountWriteQueries.bumpRevisionOnly(it) }
            }
        }

    override suspend fun deleteOwnershipsByPerson(personId: PersonId): Unit =
        withContext(dispatcher) {
            personWriteQueries.ownershipDeleteByPerson(personId.id)
        }

    override suspend fun deleteOwnershipsByAccount(accountId: AccountId): Unit =
        withContext(dispatcher) {
            personWriteQueries.ownershipDeleteByAccount(accountId.id)
        }
}
