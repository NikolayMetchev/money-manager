package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PageWithTargetIndex
import com.moneymanager.domain.model.PagingInfo
import com.moneymanager.domain.model.PagingResult
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
internal class TransactionPagingTest : AccountTransactionsScreenFixture() {
    @Test
    fun scrollingUpAfterNavigatingToTransfer_loadsNewerPage_withoutYankingBackToAnchor() {
        runMoneyManagerComposeUiTest {
            // Given: a long history where navigation lands on an old transfer, so the screen loads
            // a window centred on it with newer pages available above (hasPrevious = true).
            val now = Clock.System.now()
            val usdCurrency = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val checking = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val savings = Account(id = AccountId(2L), name = "Savings", openingDate = now)
            val transfers =
                (0 until 200).map { i ->
                    Transfer(
                        id = TransferId(i.toLong()),
                        timestamp = now - i.minutes,
                        description = "Tx $i",
                        sourceAccountId = checking.id,
                        targetAccountId = savings.id,
                        amount = Money.fromDisplayValue("100", usdCurrency),
                    )
                }
            // Rows are newest-first, so row index i is "Tx i"; the anchor sits 30 rows below the
            // top of the initial window (rows 160..199) — far enough that a yank back to it would
            // scroll the window's newest rows out of the viewport.
            val anchor = transfers[190]
            val allRows = buildAccountRows(transfers, checking.id)
            var backwardCalls = 0
            val transactionRepository: TransactionWriteRepository =
                mock(MockMode.autoUnit) {
                    every { getTransactionById(any()) } calls { [id: Long] -> flowOf(transfers.find { it.id.id == id }) }
                    every { getAccountBalances() } returns flowOf(emptyList())
                    every { getAccountIdsWithTransactions() } returns flowOf(emptySet())
                    everySuspend { getRunningBalanceByAccountPaginated(any(), any(), any(), any()) } returns
                        PagingResult(emptyList(), PagingInfo(null, null, hasMore = false))
                    everySuspend { getPageContainingTransaction(any(), any(), any(), any()) } calls
                        { args ->
                            val currencyId = args.arg<AssetId?>(3)
                            val rows = allRows.filterByCurrency(currencyId)
                            val window = rows.subList(160, 200)
                            PageWithTargetIndex(
                                items = window,
                                pagingInfo =
                                    PagingInfo(
                                        lastTimestamp = window.last().timestamp,
                                        lastId = window.last().transactionId,
                                        hasMore = false,
                                    ),
                                hasPrevious = true,
                            )
                        }
                    everySuspend { getRunningBalanceByAccountPaginatedBackward(any(), any(), any(), any(), any()) } calls
                        { args ->
                            val firstTimestamp = args.arg<Instant>(2)
                            val firstId = args.arg<TransactionId>(3)
                            val currencyId = args.arg<AssetId?>(4)
                            backwardCalls++
                            // Suspend like a real DB query: setting isLoadingPreviousPage recomposes
                            // before this returns, so if the trigger effect keys on that flag it
                            // restarts and cancels this very call — the load then never completes.
                            delay(50.milliseconds)
                            val rows = allRows.filterByCurrency(currencyId)
                            val idx =
                                rows.indexOfFirst {
                                    it.transactionId.id == firstId.id && it.timestamp == firstTimestamp
                                }
                            val start = (idx - 10).coerceAtLeast(0)
                            PagingResult(
                                items = rows.subList(start, idx),
                                pagingInfo = PagingInfo(null, null, hasMore = start > 0),
                            )
                        }
                }

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = checking.id,
                        transactionRepository = transactionRepository,
                        accountRepository = createAccountRepository(listOf(checking, savings)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usdCurrency)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        scrollToTransferId = anchor.id,
                    )
                }
            }

            // The screen centres the viewport on the anchor transaction.
            waitUntilAtLeastOneExists(hasText("Tx 190"), timeoutMillis = 5_000)
            waitForIdle()

            // When: the user scrolls to the top of the loaded window, which triggers a backward
            // load of newer transactions that get prepended to the list. Keep nudging to the top
            // until the prepended page (Tx 150..159) lands and becomes the new list head, on screen: lazy lists may
            // compose a row off-screen before the viewport reaches it.
            val list = onNodeWithTag("accountTransactionsList")
            var attempts = 0
            while (runCatching { onNodeWithText("Tx 150").assertIsDisplayed() }.isFailure && attempts < 40) {
                list.performScrollToIndex(0)
                mainClock.advanceTimeBy(100)
                waitForIdle()
                attempts++
            }

            // Then: the backward load completed and prepended newer rows (a load that keeps getting
            // cancelled — e.g. by the trigger effect restarting on its own loading flag — never
            // completes and Tx 150 never appears), and the viewport followed the user to the top
            // instead of being yanked back to the anchor.
            assertTrue(backwardCalls >= 1, "scrolling to the top should trigger a backward page load")
            onNodeWithText("Tx 150").assertIsDisplayed()
            onNodeWithText("Tx 190").assertDoesNotExist()
        }
    }

    @Test
    fun failedPageLoad_endsTheSpinnerAndSaysSo() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val account = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val transactionRepository: TransactionWriteRepository =
                mock(MockMode.autoUnit) {
                    every { getAccountBalances() } returns flowOf(emptyList())
                    every { getAccountIdsWithTransactions() } returns flowOf(emptySet())
                    everySuspend { getPageContainingTransaction(any(), any(), any(), any()) } calls
                        { throw IllegalArgumentException("Transaction not found") }
                }

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = account.id,
                        transactionRepository = transactionRepository,
                        accountRepository = createAccountRepository(listOf(account)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        scrollToTransferId = TransferId(1L),
                    )
                }
            }

            waitUntilAtLeastOneExists(hasText("Couldn't load these transactions."), timeoutMillis = 5_000)
        }
    }

    @Test
    fun navigatingToAnExcludedTransfer_showsItWhileOtherExcludedRowsStayHidden() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val account = Account(id = AccountId(1L), name = "Payroll", openingDate = now)

            fun row(
                id: Long,
                description: String,
                excluded: Boolean,
            ) = AccountRow(
                transactionId = TransferId(id),
                timestamp = now - id.minutes,
                description = description,
                accountId = account.id,
                transactionAmount = Money(100, usd),
                runningBalance = Money(100, usd),
                sourceAccountId = AccountId(2L),
                targetAccountId = account.id,
                isExcluded = excluded,
            )
            val rows = listOf(row(1L, "Gross pay", false), row(2L, "Salary", true), row(3L, "Bonus", true))
            val transactionRepository: TransactionWriteRepository =
                mock(MockMode.autoUnit) {
                    every { getAccountBalances() } returns flowOf(emptyList())
                    every { getAccountIdsWithTransactions() } returns flowOf(emptySet())
                    everySuspend { getRunningBalanceByAccountPaginated(any(), any(), any(), any()) } returns
                        PagingResult(rows, PagingInfo(null, null, hasMore = false))
                    everySuspend { getRunningBalanceByAccountPaginatedBackward(any(), any(), any(), any(), any()) } returns
                        PagingResult(emptyList(), PagingInfo(null, null, false))
                    everySuspend { getPageContainingTransaction(any(), any(), any(), any()) } returns
                        PageWithTargetIndex(
                            items = rows,
                            pagingInfo = PagingInfo(rows.last().timestamp, rows.last().transactionId, hasMore = false),
                            hasPrevious = false,
                        )
                }

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = account.id,
                        transactionRepository = transactionRepository,
                        accountRepository = createAccountRepository(listOf(account)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        scrollToTransferId = TransferId(2L),
                    )
                }
            }

            waitUntilAtLeastOneExists(hasText("Salary"), timeoutMillis = 5_000)
            onNodeWithText("Gross pay").assertExists()
            onNodeWithText("Bonus").assertDoesNotExist()
        }
    }
}
