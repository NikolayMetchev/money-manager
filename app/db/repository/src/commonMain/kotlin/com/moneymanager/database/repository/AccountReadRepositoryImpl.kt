package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.moneymanager.database.mapper.AccountMapper
import com.moneymanager.database.mapper.TransferMapper
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountMerge
import com.moneymanager.domain.model.AccountMergeContext
import com.moneymanager.domain.model.MergeId
import com.moneymanager.domain.model.MergeMovedTransfer
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.AccountReadRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class AccountReadRepositoryImpl(
    database: MoneyManagerDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AccountReadRepository {
    private val selectQueries = database.accountSelectQueries
    private val transferSelectQueries = database.transferSelectQueries
    private val mergeSelectQueries = database.accountMergeSelectQueries
    private val attributeSelectQueries = database.accountAttributeSelectQueries

    override fun getAllAccounts(): Flow<List<Account>> =
        selectQueries
            .selectAll()
            .asFlow()
            .mapToList(dispatcher)
            .map(AccountMapper::mapList)

    override fun getAccountById(id: AccountId): Flow<Account?> =
        selectQueries
            .selectById(id.id)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.let(AccountMapper::map) }

    override suspend fun getPreviousAccountNames(): Map<String, AccountId> =
        withContext(dispatcher) {
            selectQueries
                .selectPreviousAccountNames { name, accountId -> name.lowercase() to AccountId(accountId) }
                .awaitAsList()
                .toMap()
        }

    override suspend fun getAccountOwnerNames(): Map<AccountId, List<String>> =
        withContext(dispatcher) {
            selectQueries
                .selectAccountOwnerNames { accountId, first, middle, last ->
                    AccountId(accountId) to listOfNotNull(first, middle, last).joinToString(" ")
                }.awaitAsList()
                .plus(selectQueries.selectAccountOwnerAliases { accountId, alias -> AccountId(accountId) to alias }.awaitAsList())
                .groupBy({ it.first }, { it.second })
        }

    override suspend fun getAccountIdsByAttribute(
        attributeTypeId: Long,
        value: String?,
    ): Set<AccountId> =
        withContext(dispatcher) {
            attributeSelectQueries
                .selectAccountIdsByTypeAndValue(attributeTypeId, value)
                .awaitAsList()
                .mapTo(mutableSetOf(), ::AccountId)
        }

    override suspend fun countTransfersByAccount(accountId: AccountId): Long =
        withContext(dispatcher) {
            transferSelectQueries.countTransfersByAccount(accountId.id).awaitAsOne()
        }

    override suspend fun accountsWithTransfers(accountIds: Collection<AccountId>): Set<AccountId> =
        withContext(dispatcher) {
            queryInChunks(accountIds.map { it.id }, MAX_IDS_PER_TWO_SIDED_QUERY) { chunk ->
                transferSelectQueries.selectAccountsWithTransfers(chunk).awaitAsList()
            }.mapTo(mutableSetOf(), ::AccountId)
        }

    override suspend fun getTransfersBetweenAccounts(
        accountA: AccountId,
        accountB: AccountId,
    ): List<Transfer> =
        withContext(dispatcher) {
            transferSelectQueries
                .selectTransfersBetweenAccounts(
                    accountA = accountA.id,
                    accountB = accountB.id,
                    TransferMapper::mapRaw,
                ).awaitAsList()
        }

    override fun getReversibleMerges(): Flow<List<AccountMerge>> =
        mergeSelectQueries
            .selectReversible { id, survivingAccountId, deletedAccountId, deletedAccountName, transferCount ->
                AccountMerge(
                    id = MergeId(id),
                    survivingAccountId = AccountId(survivingAccountId),
                    deletedAccountId = AccountId(deletedAccountId),
                    deletedAccountName = deletedAccountName,
                    transferCount = transferCount,
                )
            }.asFlow()
            .mapToList(dispatcher)

    override fun getMergesForSurvivingAccount(accountId: AccountId): Flow<List<AccountMerge>> =
        mergeSelectQueries
            .selectBySurvivingAccount(accountId.id) {
                id,
                survivingAccountId,
                deletedAccountId,
                deletedAccountName,
                reversed,
                transferCount,
                ->
                AccountMerge(
                    id = MergeId(id),
                    survivingAccountId = AccountId(survivingAccountId),
                    deletedAccountId = AccountId(deletedAccountId),
                    deletedAccountName = deletedAccountName,
                    transferCount = transferCount,
                    reversed = reversed != 0L,
                )
            }.asFlow()
            .mapToList(dispatcher)

    override suspend fun getMergesForDeletedAccount(accountId: AccountId): List<AccountMergeContext> =
        withContext(dispatcher) {
            mergeSelectQueries
                .selectByDeletedAccount(accountId.id) { revisionId, survivingAccountId, reversed, survivingAccountName ->
                    AccountMergeContext(
                        deletedAccountRevisionId = revisionId,
                        survivingAccountId = AccountId(survivingAccountId),
                        survivingAccountName = survivingAccountName,
                        reversed = reversed != 0L,
                    )
                }.awaitAsList()
        }

    override suspend fun getMergeMovedTransfers(mergeId: MergeId): List<MergeMovedTransfer> =
        withContext(dispatcher) {
            mergeSelectQueries
                .selectTransfersForMerge(mergeId.id) { transferId, _, movedTarget ->
                    MergeMovedTransfer(
                        transferId = TransferId(transferId),
                        movedTarget = movedTarget != 0L,
                    )
                }.awaitAsList()
        }
}
