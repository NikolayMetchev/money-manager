package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PageWithTargetIndex
import com.moneymanager.domain.model.PagingInfo
import com.moneymanager.domain.model.PagingResult
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.ExchangeOrderReadRepository
import com.moneymanager.domain.repository.write.AccountAttributeWriteRepository
import com.moneymanager.domain.repository.write.AccountWriteRepository
import com.moneymanager.domain.repository.write.AttributeTypeWriteRepository
import com.moneymanager.domain.repository.write.CategoryWriteRepository
import com.moneymanager.domain.repository.write.CurrencyWriteRepository
import com.moneymanager.domain.repository.write.PersonAccountOwnershipWriteRepository
import com.moneymanager.domain.repository.write.PersonWriteRepository
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Clock
import kotlin.time.Duration

@OptIn(ExperimentalTestApi::class)
internal abstract class AccountTransactionsScreenFixture {
    /** An account holding one transfer ("Coffee", id 10), with [importEngine] provided for its writes. */
    protected fun deleteTestContent(importEngine: ImportEngine): @Composable () -> Unit {
        val now = Clock.System.now()
        val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
        val own = Account(id = AccountId(1L), name = "Checking", openingDate = now)
        val shop = Account(id = AccountId(2L), name = "Coffee Shop", openingDate = now)
        val transfer =
            Transfer(
                id = TransferId(10L),
                timestamp = now,
                description = "Coffee",
                sourceAccountId = own.id,
                targetAccountId = shop.id,
                amount = Money.fromDisplayValue("100", usd),
            )
        val transactionRepository = createTransactionRepository(listOf(transfer))
        val accountRepository = createAccountRepository(listOf(own, shop))
        val currencyRepository = createCurrencyRepository(listOf(usd))
        return {
            CompositionLocalProvider(LocalImportEngine provides importEngine) {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = own.id,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = currencyRepository,
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                    )
                }
            }
        }
    }

    protected fun createAccountRepository(accounts: List<Account>): AccountWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllAccounts() } returns flowOf(accounts)
            every { getAccountById(any()) } calls { [id: AccountId] -> flowOf(accounts.find { it.id == id }) }
            everySuspend { getAccountIdsByAttribute(any(), any()) } returns emptySet()
            everySuspend { createAccount(any(), any()) } returns AccountId(999L)
            everySuspend { createAccountsBatch(any(), any()) } returns emptyList()
            everySuspend { updateAccount(any(), any()) } returns 1L
            everySuspend { updateAccountWithAttributes(any(), any(), any(), any(), any(), any()) } returns 1L
            everySuspend { countTransfersByAccount(any()) } returns 0L
            everySuspend { getTransfersBetweenAccounts(any(), any()) } returns emptyList()
        }

    protected fun createTransactionRepository(
        transfers: List<Transfer>,
        feeLinks: Map<Long, Long> = emptyMap(),
    ): TransactionWriteRepository =
        mock(MockMode.autoUnit) {
            every { getTransactionById(any()) } calls { [id: Long] -> flowOf(transfers.find { it.id.id == id }) }
            every { getTransactionsByAccount(any()) } calls { [accountId: AccountId] ->
                flowOf(transfers.filter { it.sourceAccountId == accountId || it.targetAccountId == accountId })
            }
            every { getTransactionsByDateRange(any(), any()) } returns flowOf(emptyList())
            every { getTransactionsByAccountAndDateRange(any(), any(), any()) } returns flowOf(emptyList())
            every { getAccountBalances() } returns flowOf(emptyList())
            every { getAccountIdsWithTransactions() } returns flowOf(emptySet())
            everySuspend { getRunningBalanceByAccountPaginated(any(), any(), any(), any()) } calls
                { args ->
                    val accountId = args.arg<AccountId>(0)
                    val pageSize = args.arg<Int>(1)
                    val currencyId = args.arg<AssetId?>(3)
                    val allRows = buildAccountRows(transfers, accountId, feeLinks).filterByCurrency(currencyId)
                    val items = allRows.take(pageSize)
                    PagingResult(
                        items = items,
                        pagingInfo =
                            PagingInfo(
                                lastTimestamp = items.lastOrNull()?.timestamp,
                                lastId = items.lastOrNull()?.transactionId,
                                hasMore = allRows.size > pageSize,
                            ),
                    )
                }
            everySuspend { getRunningBalanceByAccountPaginatedBackward(any(), any(), any(), any(), any()) } returns
                PagingResult(emptyList(), PagingInfo(null, null, false))
            everySuspend { getPageContainingTransaction(any(), any(), any(), any()) } calls
                { args ->
                    val accountId = args.arg<AccountId>(0)
                    val pageSize = args.arg<Int>(2)
                    val currencyId = args.arg<AssetId?>(3)
                    val allRows = buildAccountRows(transfers, accountId, feeLinks).filterByCurrency(currencyId)
                    val items = allRows.take(pageSize)
                    PageWithTargetIndex(
                        items = items,
                        pagingInfo =
                            PagingInfo(
                                lastTimestamp = items.lastOrNull()?.timestamp,
                                lastId = items.lastOrNull()?.transactionId,
                                hasMore = allRows.size > pageSize,
                            ),
                        hasPrevious = false,
                    )
                }
        }

    /** Mirrors the repository's SQL currency filter so the test double matches production semantics. */
    protected fun List<AccountRow>.filterByCurrency(currencyId: AssetId?): List<AccountRow> =
        if (currencyId == null) this else filter { it.transactionAmount.asset.id == currencyId }

    protected fun buildAccountRows(
        transfers: List<Transfer>,
        accountId: AccountId,
        feeLinks: Map<Long, Long> = emptyMap(),
    ): List<AccountRow> =
        transfers
            .flatMap { transfer ->
                // A row is the main of a fee link if its id is a key; the fee itself if its id is a value.
                val feeTransferId = feeLinks[transfer.id.id]?.let { TransferId(it) }
                val feeParentTransferId = feeLinks.entries.firstOrNull { it.value == transfer.id.id }?.let { TransferId(it.key) }
                listOf(
                    AccountRow(
                        transactionId = transfer.id,
                        timestamp = transfer.timestamp,
                        description = transfer.description,
                        accountId = transfer.sourceAccountId,
                        transactionAmount = Money(-transfer.amount.amount, transfer.amount.asset),
                        runningBalance = transfer.amount,
                        sourceAccountId = transfer.sourceAccountId,
                        targetAccountId = transfer.targetAccountId,
                        feeTransferId = feeTransferId,
                        feeParentTransferId = feeParentTransferId,
                    ),
                    AccountRow(
                        transactionId = transfer.id,
                        timestamp = transfer.timestamp,
                        description = transfer.description,
                        accountId = transfer.targetAccountId,
                        transactionAmount = transfer.amount,
                        runningBalance = transfer.amount,
                        sourceAccountId = transfer.sourceAccountId,
                        targetAccountId = transfer.targetAccountId,
                        feeTransferId = feeTransferId,
                        feeParentTransferId = feeParentTransferId,
                    ),
                )
            }.filter { it.accountId == accountId }
            .sortedByDescending { it.timestamp }

    protected fun createCurrencyRepository(currencies: List<Currency>): CurrencyWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllCurrencies() } returns flowOf(currencies)
            every { getCurrencyById(any()) } calls { [id: CurrencyId] -> flowOf(currencies.find { it.id == id }) }
            every { getCurrencyByCode(any()) } calls { [code: String] -> flowOf(currencies.find { it.code == code }) }
            everySuspend { upsertCurrencyByCode(any(), any(), any(), any()) } returns CurrencyId(1L)
        }

    protected fun createCategoryRepository(): CategoryWriteRepository =
        mock(MockMode.autoUnit) {
            val categories =
                listOf(
                    Category(id = -1L, name = "Uncategorized"),
                    Category(id = 1L, name = "Food"),
                    Category(id = 2L, name = "Transport"),
                )
            every { getAllCategories() } returns flowOf(categories)
            every { getCategoryBalances() } returns flowOf(emptyList())
            every { getCategoryById(any()) } calls { [id: Long] -> flowOf(categories.find { it.id == id }) }
            every { getTopLevelCategories() } returns flowOf(categories.filter { it.parentId == null })
            every { getCategoriesByParent(any()) } calls { [parentId: Long] -> flowOf(categories.filter { it.parentId == parentId }) }
            everySuspend { createCategory(any(), any()) } returns 0L
        }

    protected fun createAttributeTypeRepository(): AttributeTypeWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAll() } returns flowOf(emptyList())
            every { getById(any()) } returns flowOf(null)
            every { getByName(any()) } returns flowOf(null)
            everySuspend { getOrCreate(any()) } returns AttributeTypeId(0L)
        }

    protected fun createAccountAttributeRepository(): AccountAttributeWriteRepository =
        mock(MockMode.autoUnit) {
            every { getByAccount(any()) } returns flowOf(emptyList())
            everySuspend { insert(any(), any(), any()) } returns 0L
            everySuspend { insertInCreationMode(any(), any(), any()) } returns 0L
        }

    protected fun createPersonRepository(): PersonWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllPeople() } returns flowOf(emptyList())
            every { getPersonById(any()) } returns flowOf(null)
            everySuspend { createPerson(any(), any()) } returns PersonId(0L)
        }

    protected fun createPersonAccountOwnershipRepository(): PersonAccountOwnershipWriteRepository =
        mock(MockMode.autoUnit) {
            every { getOwnershipsByPerson(any()) } returns flowOf(emptyList())
            every { getOwnershipsByAccount(any()) } returns flowOf(emptyList())
            every { getAllOwnerships() } returns flowOf(emptyList())
            every { getOwnershipById(any()) } returns flowOf(null)
            everySuspend { createOwnership(any(), any(), any()) } returns 0L
        }

    protected fun createMaintenance(): Maintenance =
        mock(MockMode.autoUnit) {
            everySuspend { reindex() } returns Duration.ZERO
            everySuspend { vacuum() } returns Duration.ZERO
            everySuspend { analyze() } returns Duration.ZERO
            everySuspend { refreshMaterializedViews() } returns Duration.ZERO
            everySuspend { fullRefreshMaterializedViews() } returns Duration.ZERO
        }

    protected fun createExchangeOrderRepository(): ExchangeOrderReadRepository =
        mock(MockMode.autoUnit) {
            every { countOrdersByAccount(any()) } returns flowOf(0L)
            every { getOrdersByAccount(any()) } returns flowOf(emptyList())
            every { getFillCountsByAccount(any()) } returns flowOf(emptyMap())
            every { getOrderById(any()) } returns flowOf(null)
            every { getFillTradesForOrder(any()) } returns flowOf(emptyList())
        }
}
