package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.moneymanager.database.mapper.AccountBalanceMapper
import com.moneymanager.database.mapper.AccountRowMapper
import com.moneymanager.database.mapper.P60TransferMapper
import com.moneymanager.database.mapper.PayslipTransferMapper
import com.moneymanager.database.mapper.PendingManualEntryMapper
import com.moneymanager.database.mapper.TransferMapper
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountBalance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.P60Transfer
import com.moneymanager.domain.model.PageWithTargetIndex
import com.moneymanager.domain.model.PagingInfo
import com.moneymanager.domain.model.PagingResult
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.PendingManualEntry
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferAttribute
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.repository.TransactionReadRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.time.Instant

class TransactionReadRepositoryImpl(
    database: MoneyManagerDatabase,
) : TransactionReadRepository {
    private val transferSelectQueries = database.transferSelectQueries
    private val transferAttributeSelectQueries = database.transferAttributeSelectQueries

    private suspend fun loadAttributesForTransfers(transfers: List<Transfer>): List<Transfer> {
        if (transfers.isEmpty()) return transfers
        val ids = transfers.map { it.id.id }
        val attributesByTransferId =
            transferAttributeSelectQueries
                .selectByTransactionIds(ids)
                .awaitAsList()
                .groupBy { TransferId(it.transaction_id) }
                .mapValues { [_, rows] ->
                    rows.map { row ->
                        TransferAttribute(
                            id = row.id,
                            transactionId = TransferId(row.transaction_id),
                            attributeType =
                                AttributeType(
                                    id = AttributeTypeId(row.attribute_type_id),
                                    name = row.attribute_type_name,
                                ),
                            value = row.attribute_value,
                            groupKey = row.group_key,
                        )
                    }
                }
        return transfers.map { it.copy(attributes = attributesByTransferId[it.id].orEmpty()) }
    }

    private suspend fun loadAttributesForTransfer(transfer: Transfer?): Transfer? {
        if (transfer == null) return null
        return loadAttributesForTransfers(listOf(transfer)).first()
    }

    override fun getTransactionById(id: Long): Flow<Transfer?> =
        transferSelectQueries
            .selectById(id, TransferMapper::mapRaw)
            .asFlow()
            .mapToOneOrNull(Dispatchers.Default)
            .map { loadAttributesForTransfer(it) }

    override suspend fun getTransactionsByIds(ids: Collection<TransferId>): Map<TransferId, Transfer> =
        withContext(Dispatchers.Default) {
            queryInChunks(ids.map { it.id }, MAX_IDS_PER_QUERY) { chunk ->
                loadAttributesForTransfers(transferSelectQueries.selectByIds(chunk, TransferMapper::mapRaw).awaitAsList())
            }.associateBy { it.id }
        }

    override fun getTransactionsByAccount(accountId: AccountId): Flow<List<Transfer>> =
        transferSelectQueries
            .selectByAccount(accountId.id, accountId.id, TransferMapper::mapRaw)
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map { loadAttributesForTransfers(it) }

    override fun getTransactionsByDateRange(
        startDate: Instant,
        endDate: Instant,
    ): Flow<List<Transfer>> =
        transferSelectQueries
            .selectByDateRange(
                startDate.toEpochMilliseconds(),
                endDate.toEpochMilliseconds(),
                TransferMapper::mapRaw,
            ).asFlow()
            .mapToList(Dispatchers.Default)
            .map { loadAttributesForTransfers(it) }

    override fun getTransactionsByAccountAndDateRange(
        accountId: AccountId,
        startDate: Instant,
        endDate: Instant,
    ): Flow<List<Transfer>> =
        transferSelectQueries
            .selectByAccountAndDateRange(
                accountId.id,
                accountId.id,
                startDate.toEpochMilliseconds(),
                endDate.toEpochMilliseconds(),
                TransferMapper::mapRaw,
            ).asFlow()
            .mapToList(Dispatchers.Default)
            .map { loadAttributesForTransfers(it) }

    override suspend fun getTransactionsByAccountsWithAttributeType(
        accountIds: Collection<AccountId>,
        attributeTypeName: String,
    ): List<Transfer> =
        withContext(Dispatchers.Default) {
            if (accountIds.isEmpty()) return@withContext emptyList()
            loadAttributesForTransfers(
                transferSelectQueries
                    .selectByAccountsWithAttributeType(accountIds.map { it.id }.distinct(), attributeTypeName, TransferMapper::mapRaw)
                    .awaitAsList(),
            )
        }

    override suspend fun getTransactionsByAccountsWithAttributeValues(
        accountIds: Collection<AccountId>,
        values: Collection<String>,
    ): List<Transfer> =
        withContext(Dispatchers.Default) {
            val ids = accountIds.map { it.id }.distinct()
            if (ids.isEmpty() || values.isEmpty()) return@withContext emptyList()
            // The account ids are bound twice per query; the values fill the rest of the variable limit.
            val valuesPerQuery = (MAX_IDS_PER_QUERY - 2 * ids.size).coerceAtLeast(1)
            val rows =
                values.distinct().chunked(valuesPerQuery).flatMap { chunk ->
                    transferSelectQueries.selectByAccountsWithAttributeValues(ids, chunk, TransferMapper::mapRaw).awaitAsList()
                }
            loadAttributesForTransfers(rows.distinctBy { it.id })
        }

    override suspend fun getUnreversedTransfersTouchingAccounts(
        accountIds: Set<AccountId>,
        amounts: Set<Money>,
        maxTimestamp: Instant,
        reversalTypeId: RelationshipTypeId,
    ): List<Transfer> =
        withContext(Dispatchers.Default) {
            if (accountIds.isEmpty() || amounts.isEmpty()) return@withContext emptyList()
            transferSelectQueries
                .selectUnreversedTransfersTouchingAccounts(
                    accountIds = accountIds.map { it.id },
                    amounts = amounts.map { it.amount.toString() },
                    maxTimestamp = maxTimestamp.toEpochMilliseconds(),
                    reversalTypeId = reversalTypeId.id,
                    TransferMapper::mapRaw,
                ).awaitAsList()
        }

    override fun getPendingManualEntries(
        entryName: String,
        relationshipTypeName: String,
    ): Flow<List<PendingManualEntry>> =
        transferSelectQueries
            .selectPendingManualEntries(
                WellKnownIds.MANUAL_ENTRY_ATTR_TYPE_NAME,
                entryName,
                relationshipTypeName,
                PendingManualEntryMapper::mapRaw,
            ).asFlow()
            .mapToList(Dispatchers.Default)

    override fun getPayslipTransfers(): Flow<List<PayslipTransfer>> =
        transferSelectQueries
            .selectPayslipTransfers(
                WellKnownIds.PAYSLIP_LINE_ATTR_TYPE_NAME,
                WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME,
                WellKnownIds.PAYSLIP_ATTR_TYPE_NAME,
                PayslipTransferMapper::mapRaw,
            ).asFlow()
            .mapToList(Dispatchers.Default)

    override fun getP60Transfers(): Flow<List<P60Transfer>> =
        transferSelectQueries
            .selectP60Transfers(
                WellKnownIds.P60_TAX_YEAR_ATTR_TYPE_NAME,
                WellKnownIds.P60_LINE_ATTR_TYPE_NAME,
                WellKnownIds.P60_TAX_CODE_ATTR_TYPE_NAME,
                WellKnownIds.P60_NI_LETTER_ATTR_TYPE_NAME,
                WellKnownIds.P60_NI_BANDS_ATTR_TYPE_NAME,
                WellKnownIds.P60_ATTR_TYPE_NAME,
                P60TransferMapper::mapRaw,
            ).asFlow()
            .mapToList(Dispatchers.Default)

    override fun getAccountBalances(): Flow<List<AccountBalance>> =
        transferSelectQueries
            .selectAllBalances()
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map(AccountBalanceMapper::mapList)

    override fun getAccountIdsWithTransactions(): Flow<Set<AccountId>> =
        transferSelectQueries
            .selectAccountIdsWithTransactions()
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map { ids -> ids.mapTo(mutableSetOf(), ::AccountId) }

    override suspend fun getRunningBalanceByAccountPaginated(
        accountId: AccountId,
        pageSize: Int,
        pagingInfo: PagingInfo?,
        assetId: AssetId?,
    ): PagingResult<AccountRow> =
        withContext(Dispatchers.Default) {
            val items =
                transferSelectQueries
                    .selectRunningBalanceByAccountPaginated(
                        accountId.id,
                        assetId?.id,
                        pagingInfo?.lastTimestamp?.toEpochMilliseconds(),
                        pagingInfo?.lastId?.id,
                        (pageSize + 1).toLong(),
                        AccountRowMapper::mapRaw,
                    ).awaitAsList()

            val hasMore = items.size > pageSize
            val pageItems = if (hasMore) items.take(pageSize) else items

            val nextPagingInfo =
                if (hasMore && pageItems.isNotEmpty()) {
                    val lastItem = pageItems.last()
                    PagingInfo(
                        lastTimestamp = lastItem.timestamp,
                        lastId = lastItem.transactionId,
                        hasMore = true,
                    )
                } else {
                    PagingInfo(
                        lastTimestamp = null,
                        lastId = null,
                        hasMore = false,
                    )
                }

            PagingResult(
                items = pageItems,
                pagingInfo = nextPagingInfo,
            )
        }

    override suspend fun getRunningBalanceByAccountPaginatedBackward(
        accountId: AccountId,
        pageSize: Int,
        firstTimestamp: Instant,
        firstId: TransactionId,
        assetId: AssetId?,
    ): PagingResult<AccountRow> =
        withContext(Dispatchers.Default) {
            val items =
                transferSelectQueries
                    .selectRunningBalanceByAccountPaginatedBackward(
                        accountId.id,
                        assetId?.id,
                        firstTimestamp.toEpochMilliseconds(),
                        firstId.id,
                        (pageSize + 1).toLong(),
                        AccountRowMapper::mapRaw,
                    ).awaitAsList()
                    // Reverse to get correct display order (newest first)
                    .reversed()

            val hasMore = items.size > pageSize
            val pageItems = if (hasMore) items.drop(1) else items

            val nextPagingInfo =
                if (hasMore && pageItems.isNotEmpty()) {
                    val firstItem = pageItems.first()
                    PagingInfo(
                        lastTimestamp = firstItem.timestamp,
                        lastId = firstItem.transactionId,
                        hasMore = true,
                    )
                } else {
                    PagingInfo(
                        lastTimestamp = null,
                        lastId = null,
                        hasMore = false,
                    )
                }

            PagingResult(
                items = pageItems,
                pagingInfo = nextPagingInfo,
            )
        }

    override suspend fun getPageContainingTransaction(
        accountId: AccountId,
        transactionId: TransactionId,
        pageSize: Int,
        assetId: AssetId?,
    ): PageWithTargetIndex<AccountRow> =
        withContext(Dispatchers.Default) {
            val timestamp =
                transferSelectQueries
                    .selectTransactionTimestamp(transactionId.id)
                    .awaitAsOneOrNull()
                    ?: throw IllegalArgumentException("Transaction not found: $transactionId")

            // Get the row position of the transaction (0-indexed, sorted by timestamp DESC)
            val rowPosition =
                transferSelectQueries
                    .getTransactionRowPosition(
                        accountId = accountId.id,
                        currencyId = assetId?.id,
                        targetTimestamp = timestamp,
                        targetId = transactionId.id,
                    ).awaitAsOne()

            // Get total count to know if there are more items
            val totalCount =
                transferSelectQueries
                    .countTransactionsByAccount(accountId.id, assetId?.id)
                    .awaitAsOne()

            // Calculate offset to center the transaction in the page
            // Try to put the transaction in the middle
            val halfPage = pageSize / 2
            val idealOffset = (rowPosition - halfPage).coerceAtLeast(0)

            // Adjust offset if we're near the end to fill the page
            val maxOffset = (totalCount - pageSize).coerceAtLeast(0)
            val offset = idealOffset.coerceAtMost(maxOffset)

            // Load the page
            val items =
                transferSelectQueries
                    .selectRunningBalanceByAccountOffset(
                        accountId = accountId.id,
                        currencyId = assetId?.id,
                        limit = pageSize.toLong(),
                        offset = offset,
                        mapper = AccountRowMapper::mapRaw,
                    ).awaitAsList()

            // Calculate if there are more items after this page
            val hasMore = (offset + items.size) < totalCount

            val pagingInfo =
                if (hasMore && items.isNotEmpty()) {
                    val lastItem = items.last()
                    PagingInfo(
                        lastTimestamp = lastItem.timestamp,
                        lastId = lastItem.transactionId,
                        hasMore = true,
                    )
                } else {
                    PagingInfo(
                        lastTimestamp = null,
                        lastId = null,
                        hasMore = false,
                    )
                }

            PageWithTargetIndex(
                items = items,
                pagingInfo = pagingInfo,
                hasPrevious = offset > 0,
            )
        }
}
