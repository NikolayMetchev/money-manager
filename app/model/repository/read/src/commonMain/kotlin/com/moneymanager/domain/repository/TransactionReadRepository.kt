package com.moneymanager.domain.repository

import com.moneymanager.domain.model.AccountBalance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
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
import com.moneymanager.domain.model.TransferId
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

interface TransactionReadRepository {
    fun getTransactionById(id: Long): Flow<Transfer?>

    /**
     * Batch lookup of transfers (with attributes) by id, for callers that would otherwise issue one
     * [getTransactionById] round trip per id — e.g. the re-import planner diffing thousands of
     * already-imported rows. Ids that no longer resolve are simply absent from the result.
     */
    suspend fun getTransactionsByIds(ids: Collection<TransferId>): Map<TransferId, Transfer>

    fun getTransactionsByAccount(accountId: AccountId): Flow<List<Transfer>>

    fun getTransactionsByDateRange(
        startDate: Instant,
        endDate: Instant,
    ): Flow<List<Transfer>>

    fun getTransactionsByAccountAndDateRange(
        accountId: AccountId,
        startDate: Instant,
        endDate: Instant,
    ): Flow<List<Transfer>>

    /** Transfers on any of [accountIds] carrying an attribute of type [attributeTypeName], at any date. */
    suspend fun getTransactionsByAccountsWithAttributeType(
        accountIds: Collection<AccountId>,
        attributeTypeName: String,
    ): List<Transfer>

    /** Transfers on any of [accountIds] carrying an attribute (of any type) whose value is one of [values], at any date. */
    suspend fun getTransactionsByAccountsWithAttributeValues(
        accountIds: Collection<AccountId>,
        values: Collection<String>,
    ): List<Transfer>

    fun getAccountBalances(): Flow<List<AccountBalance>>

    /** Every account a transfer or trade touches, including those excluded from balances. */
    fun getAccountIdsWithTransactions(): Flow<Set<AccountId>>

    /**
     * Transfers a manual-entry rule tagged [entryName] (the `manual-entry` attribute) that have no
     * [relationshipTypeName] relationship with them as the primary yet: the entries still to be typed in.
     */
    fun getPendingManualEntries(
        entryName: String,
        relationshipTypeName: String,
    ): Flow<List<PendingManualEntry>>

    /** Every transfer of a payslip (see [PayslipTransfer]), oldest first. */
    fun getPayslipTransfers(): Flow<List<PayslipTransfer>>

    /** Every transfer of a P60 (see [P60Transfer]), oldest first. */
    fun getP60Transfers(): Flow<List<P60Transfer>>

    /**
     * Transfers touching any of [accountIds] (as source or target) whose amount is one of [amounts]
     * at or before [maxTimestamp] and not yet the related end of a [reversalTypeId] relationship,
     * newest first. Loaded once per import batch by the import engine, which pairs
     * refunds/cancellations with the movements they reverse in memory.
     */
    suspend fun getUnreversedTransfersTouchingAccounts(
        accountIds: Set<AccountId>,
        amounts: Set<Money>,
        maxTimestamp: Instant,
        reversalTypeId: RelationshipTypeId,
    ): List<Transfer>

    /**
     * @param assetId When set, only transactions in this asset are returned (and counted for paging).
     */
    suspend fun getRunningBalanceByAccountPaginated(
        accountId: AccountId,
        pageSize: Int,
        pagingInfo: PagingInfo?,
        assetId: AssetId? = null,
    ): PagingResult<AccountRow>

    /**
     * Loads older transactions (backward pagination - items that come before the current first item).
     * Used when user scrolls up after navigating to a transaction in the middle of the list.
     *
     * @param accountId The account to load transactions for
     * @param pageSize The number of transactions to load
     * @param firstTimestamp Timestamp of the first item in the current list
     * @param firstId ID of the first item in the current list
     * @param assetId When set, only transactions in this asset are returned (and counted for paging)
     * @return A PagingResult containing items to prepend (in correct display order)
     */
    suspend fun getRunningBalanceByAccountPaginatedBackward(
        accountId: AccountId,
        pageSize: Int,
        firstTimestamp: Instant,
        firstId: TransactionId,
        assetId: AssetId? = null,
    ): PagingResult<AccountRow>

    /**
     * Loads a page of transactions centered around a specific transaction.
     * Tries to load equal amounts before and after the target transaction.
     * If there aren't enough on one side, loads more from the other side.
     *
     * @param accountId The account to load transactions for
     * @param transactionId The transaction to center the page around
     * @param pageSize The number of transactions to load
     * @param assetId When set, positions and pages within only this asset's transactions
     * @return A PagingResult containing the transactions and the index of the target transaction within the page
     */
    suspend fun getPageContainingTransaction(
        accountId: AccountId,
        transactionId: TransactionId,
        pageSize: Int,
        assetId: AssetId? = null,
    ): PageWithTargetIndex<AccountRow>
}
