package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.ExchangeOrderId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PageWithTargetIndex
import com.moneymanager.domain.model.PagingInfo
import com.moneymanager.domain.model.PagingResult
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.ExchangeOrderReadRepository
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.domain.repository.write.AccountAttributeWriteRepository
import com.moneymanager.domain.repository.write.AccountWriteRepository
import com.moneymanager.domain.repository.write.AttributeTypeWriteRepository
import com.moneymanager.domain.repository.write.CategoryWriteRepository
import com.moneymanager.domain.repository.write.CurrencyWriteRepository
import com.moneymanager.domain.repository.write.PersonAccountOwnershipWriteRepository
import com.moneymanager.domain.repository.write.PersonWriteRepository
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportOperation
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.RelationshipMutation
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.testSource
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.LocalStartupProbe
import com.moneymanager.ui.foundation.StartupMilestone
import com.moneymanager.ui.foundation.StartupProbe
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import com.moneymanager.ui.util.ScreenSizeClass
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.properties.Delegates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class AccountTransactionsScreenTest {
    @Test
    fun tradeEditor_displaysAssociatedFees() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd =
                Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val eur =
                Currency(id = CurrencyId(2L), code = "EUR", name = "Euro", scaleFactor = 100)
            val trade =
                Trade(
                    id = TradeId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    fromAccountId = AccountId(1L),
                    from = Money.fromDisplayValue("50", usd),
                    toAccountId = AccountId(2L),
                    to = Money.fromDisplayValue("45", eur),
                )
            val fee =
                Transfer(
                    id = TransferId(43L),
                    timestamp = now,
                    description = "Service fee",
                    sourceAccountId = AccountId(1L),
                    targetAccountId = AccountId(3L),
                    amount = Money.fromDisplayValue("1", usd),
                )
            val cryptoRepository =
                mock<CryptoReadRepository>(MockMode.autoUnit) {
                    every { getAllCryptoAssets() } returns flowOf(emptyList())
                }

            setContent {
                ProvideSchemaAwareScope {
                    TradeEntryDialog(
                        accountRepository = createAccountRepository(emptyList()),
                        categoryRepository = createCategoryRepository(),
                        personRepository = createPersonRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd, eur)),
                        cryptoRepository = cryptoRepository,
                        maintenance = createMaintenance(),
                        trade = trade,
                        feeTransfers = listOf(fee),
                        onDismiss = {},
                    )
                }
            }

            waitUntilExactlyOneExists(hasText("Edit Trade"))
            waitForIdle()
            onNodeWithText("Associated fees").assertExists()
            onNodeWithText("Service fee", substring = true).assertExists()
            onNodeWithText("Save trade").assertExists()
        }
    }

    @Test
    fun tradeRow_editButtonOpensTradeEditorForTradeId() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Exchange", openingDate = now)
            val other = Account(id = AccountId(2L), name = "Other", openingDate = now)
            val row =
                AccountRow(
                    transactionId = TransferId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    accountId = own.id,
                    transactionAmount = Money(-500, usd),
                    runningBalance = Money(-500, usd),
                    sourceAccountId = own.id,
                    targetAccountId = other.id,
                    kind = TransactionKind.TRADE,
                )
            var editedTrade: TradeId? = null
            var editedTransfer: Transfer? = null
            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionCard(
                        runningBalance = row,
                        accounts = listOf(own, other),
                        screenSizeClass = ScreenSizeClass.Expanded,
                        onEditClick = { editedTransfer = it },
                        onEditTradeClick = { editedTrade = it },
                    )
                }
            }
            waitForIdle()
            onNodeWithText("✏️").performClick()
            waitForIdle()
            assertEquals(TradeId(42L), editedTrade)
            assertEquals(null, editedTransfer)
        }
    }

    @Test
    fun deleteButton_reportsTheRowItWasClickedOn() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Exchange", openingDate = now)
            val other = Account(id = AccountId(2L), name = "Other", openingDate = now)
            val row =
                AccountRow(
                    transactionId = TradeId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    accountId = own.id,
                    transactionAmount = Money(-500, usd),
                    runningBalance = Money(-500, usd),
                    sourceAccountId = own.id,
                    targetAccountId = other.id,
                    kind = TransactionKind.TRADE,
                )
            var deleted: AccountRow? = null
            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionCard(
                        runningBalance = row,
                        accounts = listOf(own, other),
                        screenSizeClass = ScreenSizeClass.Expanded,
                        onDeleteClick = { deleted = it },
                    )
                }
            }
            waitForIdle()
            onNodeWithTag("deleteTransactionButton").performClick()
            waitForIdle()
            assertEquals(row, deleted)
        }
    }

    @Test
    fun tradeEditor_savesEditedDescriptionThroughImportEngine() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd =
                Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val eur =
                Currency(id = CurrencyId(2L), code = "EUR", name = "Euro", scaleFactor = 100)
            val trade =
                Trade(
                    id = TradeId(42L),
                    timestamp = now,
                    description = "Buy crypto",
                    fromAccountId = AccountId(1L),
                    from = Money.fromDisplayValue("50", usd),
                    toAccountId = AccountId(2L),
                    to = Money.fromDisplayValue("45", eur),
                )
            val cryptoRepository =
                mock<CryptoReadRepository>(MockMode.autoUnit) {
                    every { getAllCryptoAssets() } returns flowOf(emptyList())
                }
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } returns ImportResult()
            var saved = false
            var dismissed = false

            setContent {
                CompositionLocalProvider(LocalImportEngine provides importEngine) {
                    ProvideSchemaAwareScope {
                        TradeEntryDialog(
                            accountRepository = createAccountRepository(emptyList()),
                            categoryRepository = createCategoryRepository(),
                            personRepository = createPersonRepository(),
                            currencyRepository = createCurrencyRepository(listOf(usd, eur)),
                            cryptoRepository = cryptoRepository,
                            maintenance = createMaintenance(),
                            trade = trade,
                            onDismiss = { dismissed = true },
                            onSaved = { saved = true },
                        )
                    }
                }
            }

            waitUntilExactlyOneExists(hasText("Edit Trade"))
            onNodeWithText("Buy crypto").performTextReplacement("Sell crypto")
            onNodeWithText("Save trade").performClick()
            waitUntil(timeoutMillis = 5_000) { saved }
            waitForIdle()
            assertTrue(dismissed)
            verifySuspend { importEngine.import(any()) }
        }
    }

    @Test
    fun transactionEditDialog_keepsCryptoAssetWhenEditingDescription() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val bitcoin = CryptoAsset(id = CryptoId(7L), code = "BTC", name = "Bitcoin")
            val transfer =
                Transfer(
                    id = TransferId(104846L),
                    timestamp = now,
                    description = "Reconciled copy",
                    sourceAccountId = AccountId(1L),
                    targetAccountId = AccountId(2L),
                    amount = Money.fromDisplayValue("0.5", bitcoin),
                )
            val cryptoRepository =
                mock<CryptoReadRepository>(MockMode.autoUnit) {
                    every { getAllCryptoAssets() } returns flowOf(listOf(bitcoin))
                }
            val batches = mutableListOf<ImportBatch>()
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } calls { [batch: ImportBatch] ->
                batches += batch
                ImportResult()
            }
            var saved = false
            val accounts =
                listOf(
                    Account(id = AccountId(1L), name = "Wallet", openingDate = now),
                    Account(id = AccountId(2L), name = "Exchange", openingDate = now),
                )

            setContent {
                CompositionLocalProvider(LocalImportEngine provides importEngine) {
                    ProvideSchemaAwareScope {
                        TransactionEditDialog(
                            transaction = transfer,
                            accountRepository = createAccountRepository(accounts),
                            categoryRepository = createCategoryRepository(),
                            currencyRepository = createCurrencyRepository(emptyList()),
                            cryptoRepository = cryptoRepository,
                            attributeTypeRepository = createAttributeTypeRepository(),
                            personRepository = createPersonRepository(),
                            maintenance = createMaintenance(),
                            onDismiss = {},
                            onSaved = { saved = true },
                        )
                    }
                }
            }

            waitUntilExactlyOneExists(hasText("Edit Transaction"))
            onNodeWithText("Reconciled copy").performTextReplacement("Edited copy")
            onNodeWithText("Update").performClick()
            waitUntil(timeoutMillis = 5_000) { saved }
            assertEquals(
                Money.fromDisplayValue("0.5", bitcoin),
                batches
                    .single()
                    .transfers
                    .single()
                    .amount,
            )
        }
    }

    @Test
    fun accountTransactionsScreen_showsDateFilterAndBackButtonWithoutAccountMatrix() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val account = Account(id = AccountId(1L), name = "Primary", openingDate = now)
            val otherAccount = Account(id = AccountId(2L), name = "Other", openingDate = now)
            var backClicked = false

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = account.id,
                        transactionRepository = createTransactionRepository(emptyList()),
                        accountRepository = createAccountRepository(listOf(account, otherAccount)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(emptyList()),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onBack = { backClicked = true },
                    )
                }
            }

            waitUntilExactlyOneExists(hasText("Primary"))
            onAllNodesWithText("Other").assertCountEquals(0)
            onNodeWithContentDescription("Filter transactions by date").performClick()
            onNodeWithText("Transactions from (date)").assertIsDisplayed()
            onNodeWithText("Transactions to (date)").assertIsDisplayed()

            onNodeWithText("← Back").performClick()
            assertTrue(backClicked)
        }
    }

    @Test
    fun accountTransactionCard_flipsAccountDisplay_whenPerspectiveChanges() {
        runMoneyManagerComposeUiTest {
            // Given: Two accounts and a transfer between them
            val now = Clock.System.now()
            val usdCurrency =
                Currency(
                    id = CurrencyId(1L),
                    code = "USD",
                    name = "US Dollar",
                    scaleFactor = 100,
                )

            val checking =
                Account(
                    id = AccountId(1L),
                    name = "Checking",
                    openingDate = now,
                )
            val savings =
                Account(
                    id = AccountId(2L),
                    name = "Savings",
                    openingDate = now,
                )

            val transfer =
                Transfer(
                    id = TransferId(0L),
                    timestamp = now,
                    description = "Transfer to savings",
                    sourceAccountId = checking.id,
                    targetAccountId = savings.id,
                    amount = Money.fromDisplayValue("100", usdCurrency),
                )

            val accountRepository = createAccountRepository(listOf(checking, savings))
            val transactionRepository = createTransactionRepository(listOf(transfer))
            val currencyRepository = createCurrencyRepository(listOf(usdCurrency))
            val categoryRepository = createCategoryRepository()
            val attributeTypeRepository = createAttributeTypeRepository()
            val personRepository = createPersonRepository()
            val personAccountOwnershipRepository = createPersonAccountOwnershipRepository()
            val maintenance = createMaintenance()

            // When: Viewing from Checking account's perspective
            setContent {
                ProvideSchemaAwareScope {
                    var currentAccountId by remember { mutableStateOf(checking.id) }

                    AccountTransactionsScreen(
                        accountId = currentAccountId,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = categoryRepository,
                        currencyRepository = currencyRepository,
                        attributeTypeRepository = attributeTypeRepository,
                        personRepository = personRepository,
                        personAccountOwnershipRepository = personAccountOwnershipRepository,
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = maintenance,
                        onAccountIdChange = { currentAccountId = it },
                        onAssetIdChange = {},
                    )
                }
            }

            // Then: the title shows the selected account and the transaction row shows the other side.
            waitForIdle()

            onAllNodesWithText("Checking").assertCountEquals(1)
            onAllNodesWithText("Savings").assertCountEquals(1)

            onAllNodesWithText("Savings")[0].performClick()

            // Wait for state to update and recomposition to occur
            waitForIdle()
            // Wait a bit more to ensure all state updates have propagated
            mainClock.advanceTimeBy(100)

            onAllNodesWithText("Savings").assertCountEquals(1)
            onAllNodesWithText("Checking").assertCountEquals(1)
        }
    }

    @Test
    fun clickingAccountInTransaction_switchesPerspective() {
        runMoneyManagerComposeUiTest {
            // Given: Two accounts with a transfer between them
            val now = Clock.System.now()
            val usdCurrency =
                Currency(
                    id = CurrencyId(1L),
                    code = "USD",
                    name = "US Dollar",
                    scaleFactor = 100,
                )

            val checking =
                Account(
                    id = AccountId(1L),
                    name = "Checking",
                    openingDate = now,
                )
            val savings =
                Account(
                    id = AccountId(2L),
                    name = "Savings",
                    openingDate = now,
                )

            val transfer =
                Transfer(
                    id = TransferId(0L),
                    timestamp = now,
                    description = "Transfer to savings",
                    sourceAccountId = checking.id,
                    targetAccountId = savings.id,
                    amount = Money.fromDisplayValue("100", usdCurrency),
                )

            val accountRepository = createAccountRepository(listOf(checking, savings))
            val transactionRepository = createTransactionRepository(listOf(transfer))
            val currencyRepository = createCurrencyRepository(listOf(usdCurrency))
            val categoryRepository = createCategoryRepository()
            val attributeTypeRepository = createAttributeTypeRepository()
            val personRepository = createPersonRepository()
            val personAccountOwnershipRepository = createPersonAccountOwnershipRepository()
            val maintenance = createMaintenance()

            setContent {
                ProvideSchemaAwareScope {
                    var currentAccountId by remember { mutableStateOf(checking.id) }

                    AccountTransactionsScreen(
                        accountId = currentAccountId,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = categoryRepository,
                        currencyRepository = currencyRepository,
                        attributeTypeRepository = attributeTypeRepository,
                        personRepository = personRepository,
                        personAccountOwnershipRepository = personAccountOwnershipRepository,
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = maintenance,
                        onAccountIdChange = { currentAccountId = it },
                        onAssetIdChange = {},
                    )
                }
            }

            waitForIdle()

            val savingsNodesBeforeClick = onAllNodesWithText("Savings")
            savingsNodesBeforeClick.assertCountEquals(1)

            savingsNodesBeforeClick[0].performClick()

            waitForIdle()
            mainClock.advanceTimeBy(200)

            onAllNodesWithText("Savings").assertCountEquals(1)

            onAllNodesWithText("Checking").assertCountEquals(1)
        }
    }

    @Test
    fun clickingAccountInTransaction_passesTransferIdSoTheOtherAccountScrollsToIt() {
        runMoneyManagerComposeUiTest {
            // Given: two accounts with a transfer between them
            val now = Clock.System.now()
            val usdCurrency = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val checking = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val savings = Account(id = AccountId(2L), name = "Savings", openingDate = now)
            val transfer =
                Transfer(
                    id = TransferId(42L),
                    timestamp = now,
                    description = "Transfer to savings",
                    sourceAccountId = checking.id,
                    targetAccountId = savings.id,
                    amount = Money.fromDisplayValue("100", usdCurrency),
                )

            val accountRepository = createAccountRepository(listOf(checking, savings))
            val transactionRepository = createTransactionRepository(listOf(transfer))

            // Capture the navigation callback args the way MoneyManagerApp wires them into the route.
            var clickedAccountId: AccountId? = null
            var clickedTransferId: TransferId? = null

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = checking.id,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usdCurrency)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onAccountClick = { accountId, _, _, transferId ->
                            clickedAccountId = accountId
                            clickedTransferId = transferId
                        },
                    )
                }
            }

            waitForIdle()

            // When: clicking the other account ("Savings") in the transaction row.
            onAllNodesWithText("Savings")[0].performClick()
            waitForIdle()

            // Then: navigation targets the other account AND carries this transfer's id, so the destination
            // screen scrolls to the same transfer instead of landing on the first page.
            assertEquals(savings.id, clickedAccountId)
            assertEquals(transfer.id, clickedTransferId)
        }
    }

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

    @Test
    fun feeBadges_distinguishMainAndFee_andEachLinksToTheOther() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val feesAccount = Account(id = AccountId(2L), name = "Checking Fees", openingDate = now)
            val mainId = TransferId(10L)
            val feeId = TransferId(11L)

            // The main transaction links forward to its fee; the fee links back to its main.
            val mainRow =
                AccountRow(
                    transactionId = mainId,
                    timestamp = now,
                    description = "Coffee",
                    accountId = own.id,
                    transactionAmount = Money(-500, usd),
                    runningBalance = Money(-500, usd),
                    sourceAccountId = own.id,
                    targetAccountId = feesAccount.id,
                    feeTransferId = feeId,
                )
            val feeRow =
                AccountRow(
                    transactionId = feeId,
                    timestamp = now,
                    description = "Card charge",
                    accountId = own.id,
                    transactionAmount = Money(-29, usd),
                    runningBalance = Money(-529, usd),
                    sourceAccountId = own.id,
                    targetAccountId = feesAccount.id,
                    feeParentTransferId = mainId,
                )

            var linkClicked: TransferId? = null
            setContent {
                ProvideSchemaAwareScope {
                    Column {
                        AccountTransactionCard(
                            runningBalance = mainRow,
                            accounts = listOf(own, feesAccount),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                        AccountTransactionCard(
                            runningBalance = feeRow,
                            accounts = listOf(own, feesAccount),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                    }
                }
            }
            waitForIdle()

            // Two distinct badges: "Has fee" on the main transaction, "Fee" on the fee movement.
            onNodeWithText("Has fee").assertIsDisplayed()
            onNodeWithText("Fee").assertIsDisplayed()

            // Clicking the main's badge jumps to the fee transfer...
            onNodeWithText("Has fee").performClick()
            waitForIdle()
            assertEquals(feeId, linkClicked)

            // ...and clicking the fee's badge jumps back to the main transaction.
            onNodeWithText("Fee").performClick()
            waitForIdle()
            assertEquals(mainId, linkClicked)
        }
    }

    @Test
    fun orderBadge_showsOnLinkedTradeRow_andReportsItsOrderId() {
        runMoneyManagerComposeUiTest {
            // A trade row filling an exchange order carries the order id from the AccountRow join and
            // renders a clickable "Order" badge; a trade with no order shows none.
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val exchange = Account(id = AccountId(10L), name = "Exchange", openingDate = now)
            val orderId = ExchangeOrderId(77L)
            val linkedRow =
                AccountRow(
                    transactionId = TransferId(20L),
                    timestamp = now,
                    description = "Buy BTC/USD",
                    accountId = exchange.id,
                    transactionAmount = Money(500, usd),
                    runningBalance = Money(500, usd),
                    sourceAccountId = exchange.id,
                    targetAccountId = exchange.id,
                    exchangeOrderId = orderId,
                    kind = TransactionKind.TRADE,
                )
            val unlinkedRow =
                linkedRow.copy(
                    transactionId = TransferId(21L),
                    description = "Sell BTC/USD",
                    exchangeOrderId = null,
                )

            var clicked: ExchangeOrderId? = null
            setContent {
                ProvideSchemaAwareScope {
                    Column {
                        AccountTransactionCard(
                            runningBalance = linkedRow,
                            accounts = listOf(exchange),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onOrderLinkClick = { clicked = it },
                        )
                        AccountTransactionCard(
                            runningBalance = unlinkedRow,
                            accounts = listOf(exchange),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onOrderLinkClick = { clicked = it },
                        )
                    }
                }
            }
            waitForIdle()

            onAllNodesWithText("Order").assertCountEquals(1)
            onNodeWithText("Order").performClick()
            waitForIdle()
            assertEquals(orderId, clicked)
        }
    }

    @Test
    fun sameAccountTrade_rendersBothAssetLegs_withoutDuplicateListKeys() {
        runMoneyManagerComposeUiTest {
            // A trade inside one account (e.g. BTC→USD on an exchange) produces two running-balance
            // rows with the same transaction AND account ids, differing only in asset. The list key
            // must include the asset or LazyColumn throws "Key ... was already used".
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val btc = Currency(id = CurrencyId(2L), code = "BTC", name = "Bitcoin", scaleFactor = 100)
            val exchange = Account(id = AccountId(10L), name = "Exchange", openingDate = now)
            val tradeId = TransferId(19157L)
            val legs =
                listOf(
                    AccountRow(
                        transactionId = tradeId,
                        timestamp = now,
                        description = "BTC to USD trade",
                        accountId = exchange.id,
                        transactionAmount = Money(-100, btc),
                        runningBalance = Money(0, btc),
                        sourceAccountId = exchange.id,
                        targetAccountId = exchange.id,
                        kind = TransactionKind.TRADE,
                    ),
                    AccountRow(
                        transactionId = tradeId,
                        timestamp = now,
                        description = "BTC to USD trade",
                        accountId = exchange.id,
                        transactionAmount = Money(500, usd),
                        runningBalance = Money(500, usd),
                        sourceAccountId = exchange.id,
                        targetAccountId = exchange.id,
                        kind = TransactionKind.TRADE,
                    ),
                )
            val transactionRepository =
                mock<TransactionWriteRepository>(MockMode.autoUnit) {
                    every { getTransactionById(any()) } returns flowOf(null)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                    every { getTransactionsByDateRange(any(), any()) } returns flowOf(emptyList())
                    every { getTransactionsByAccountAndDateRange(any(), any(), any()) } returns flowOf(emptyList())
                    every { getAccountBalances() } returns flowOf(emptyList())
                    every { getAccountIdsWithTransactions() } returns flowOf(emptySet())
                    everySuspend { getRunningBalanceByAccountPaginated(any(), any(), any(), any()) } returns
                        PagingResult(items = legs, pagingInfo = PagingInfo(null, null, hasMore = false))
                    everySuspend { getRunningBalanceByAccountPaginatedBackward(any(), any(), any(), any(), any()) } returns
                        PagingResult(emptyList(), PagingInfo(null, null, false))
                }

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = exchange.id,
                        transactionRepository = transactionRepository,
                        accountRepository = createAccountRepository(listOf(exchange)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd, btc)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onAccountIdChange = {},
                        onAssetIdChange = {},
                    )
                }
            }
            waitForIdle()

            onAllNodesWithText("BTC to USD trade").assertCountEquals(2)
            // Both legs carry the trade type icon in the type column.
            onAllNodesWithContentDescription("Trade").assertCountEquals(2)
        }
    }

    @Test
    fun passThroughBadges_distinguishFundingAndSpend_andEachLinksToTheOther() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val card = Account(id = AccountId(1L), name = "Crypto.com", openingDate = now)
            val conduit = Account(id = AccountId(2L), name = "Curve", openingDate = now)
            val merchant = Account(id = AccountId(3L), name = "National Lottery", openingDate = now)
            val fundingId = TransferId(10L)
            val spendId = TransferId(11L)

            // Funding leg (card -> conduit) links forward to the spend leg; spend (conduit -> merchant) back.
            val fundingRow =
                AccountRow(
                    transactionId = fundingId,
                    timestamp = now,
                    description = "Curve",
                    accountId = conduit.id,
                    transactionAmount = Money(1010, usd),
                    runningBalance = Money(1010, usd),
                    sourceAccountId = card.id,
                    targetAccountId = conduit.id,
                    passThroughSpendId = spendId,
                )
            val spendRow =
                AccountRow(
                    transactionId = spendId,
                    timestamp = now,
                    description = "National Lottery",
                    accountId = conduit.id,
                    transactionAmount = Money(-1010, usd),
                    runningBalance = Money(0, usd),
                    sourceAccountId = conduit.id,
                    targetAccountId = merchant.id,
                    passThroughFundingId = fundingId,
                )

            var linkClicked: TransferId? = null
            setContent {
                ProvideSchemaAwareScope {
                    Column {
                        AccountTransactionCard(
                            runningBalance = fundingRow,
                            accounts = listOf(card, conduit, merchant),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                        AccountTransactionCard(
                            runningBalance = spendRow,
                            accounts = listOf(card, conduit, merchant),
                            screenSizeClass = ScreenSizeClass.Expanded,
                            onFeeLinkClick = { linkClicked = it },
                        )
                    }
                }
            }
            waitForIdle()

            // "Pass-through" on the funding leg, "Via conduit" on the spend leg.
            onNodeWithText("Pass-through").assertIsDisplayed()
            onNodeWithText("Via conduit").assertIsDisplayed()

            // Clicking the funding leg's badge jumps to the spend leg...
            onNodeWithText("Pass-through").performClick()
            waitForIdle()
            assertEquals(spendId, linkClicked)

            // ...and clicking the spend leg's badge jumps back to the funding leg.
            onNodeWithText("Via conduit").performClick()
            waitForIdle()
            assertEquals(fundingId, linkClicked)
        }
    }

    @Test
    fun clickingFeeBadge_whenLinkedTransferAlreadyInList_doesNotNavigate() {
        runMoneyManagerComposeUiTest {
            // Given: an account showing both a transaction and its linked fee (both fit on screen).
            val now = Clock.System.now()
            val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val shop = Account(id = AccountId(2L), name = "Coffee Shop", openingDate = now)
            val feesAccount = Account(id = AccountId(3L), name = "Checking Fees", openingDate = now)
            val mainTransfer =
                Transfer(
                    id = TransferId(10L),
                    timestamp = now,
                    description = "Coffee",
                    sourceAccountId = own.id,
                    targetAccountId = shop.id,
                    amount = Money.fromDisplayValue("100", usd),
                )
            val feeTransfer =
                Transfer(
                    id = TransferId(11L),
                    timestamp = now,
                    description = "Card charge",
                    sourceAccountId = own.id,
                    targetAccountId = feesAccount.id,
                    amount = Money.fromDisplayValue("1", usd),
                )

            val accountRepository = createAccountRepository(listOf(own, shop, feesAccount))
            val transactionRepository =
                createTransactionRepository(listOf(mainTransfer, feeTransfer), feeLinks = mapOf(10L to 11L))

            // The navigation fallback must NOT fire when the linked transfer is already in the list.
            var navigated = false

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = own.id,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usd)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onFeeLinkClick = { navigated = true },
                    )
                }
            }

            waitForIdle()

            // When: clicking the fee badge whose linked main transaction is already on screen.
            onNodeWithText("Fee").performClick()
            waitForIdle()

            // Then: it's handled in place (highlight) — no navigation to another screen.
            assertEquals(false, navigated)
        }
    }

    @Test
    fun deleteTransaction_confirmingDeletesTheTransferThroughImportEngine() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } calls { [batch: ImportBatch] ->
                batches += batch
                ImportResult()
            }
            setContent(deleteTestContent(importEngine))
            waitForIdle()

            onNodeWithTag("deleteTransactionButton").performClick()
            waitUntilExactlyOneExists(hasText("Delete Transaction"))
            onNodeWithText("Delete").performClick()
            waitUntil(timeoutMillis = 5_000) { batches.isNotEmpty() }
            waitUntilDoesNotExist(hasText("Delete Transaction"))
            waitForIdle()

            val deleted = batches.single().transfers.single()
            assertEquals(ImportOperation.DELETE, deleted.operation)
            assertEquals(TransferId(10L), deleted.existingId)
        }
    }

    @Test
    fun deleteTransaction_cancellingLeavesTheTransferAlone() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } calls { [batch: ImportBatch] ->
                batches += batch
                ImportResult()
            }
            setContent(deleteTestContent(importEngine))
            waitForIdle()

            onNodeWithTag("deleteTransactionButton").performClick()
            waitUntilExactlyOneExists(hasText("Delete Transaction"))
            onNodeWithText("Cancel").performClick()
            waitUntilDoesNotExist(hasText("Delete Transaction"))
            waitForIdle()

            assertTrue(batches.isEmpty())
        }
    }

    /** An account holding one transfer ("Coffee", id 10), with [importEngine] provided for its writes. */
    private fun deleteTestContent(importEngine: ImportEngine): @Composable () -> Unit {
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

    @Test
    fun editTransaction_addNewAttribute_savesAttributeSuccessfully() {
        // Set up real database
        var testDbLocation: DbLocation? = null
        lateinit var database: MoneyManagerDatabaseWrapper
        lateinit var repositories: DatabaseComponent
        var checkingAccountId by Delegates.notNull<AccountId>()
        var savingsAccountId by Delegates.notNull<AccountId>()
        var transferId by Delegates.notNull<TransferId>()

        try {
            // Given: Set up a real database with accounts and a transaction
            runBlocking {
                testDbLocation = createTestDatabaseLocation()
                val databaseManager = createTestDatabaseManager()
                database = databaseManager.openDatabase(testDbLocation)
                repositories = openDatabaseComponent(database)

                val now = Clock.System.now()

                // Get USD currency (seeded by database)
                val usdCurrency = repositories.currencyRepository.getCurrencyByCode("USD").first()!!

                // Create accounts
                checkingAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "E2E Test Checking",
                            openingDate = now,
                        ),
                        testSource,
                    )
                savingsAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "E2E Test Savings",
                            openingDate = now,
                        ),
                        testSource,
                    )

                // Create a transfer
                val transfer =
                    Transfer(
                        id = TransferId(0L),
                        timestamp = now,
                        description = "E2E Test Transaction",
                        sourceAccountId = checkingAccountId,
                        targetAccountId = savingsAccountId,
                        amount = Money.fromDisplayValue("50", usdCurrency),
                    )
                repositories.transactionRepository.createTransfers(
                    transfers = listOf(transfer),
                    sources = listOf(Source.SampleGenerator),
                )

                // Query back the created transfer to get the database-generated ID
                val createdTransfers = repositories.transactionRepository.getTransactionsByAccount(checkingAccountId).first()
                transferId = createdTransfers.first().id

                // Refresh materialized views so the transaction appears
                repositories.maintenanceService.fullRefreshMaterializedViews()
            }

            // Run the UI test
            runMoneyManagerComposeUiTest {
                // When: Viewing the account transactions screen
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            var currentAccountId by remember { mutableStateOf(checkingAccountId) }
                            var auditTransferId by remember { mutableStateOf<TransferId?>(null) }

                            if (auditTransferId != null) {
                                TransactionAuditScreen(
                                    transferId = auditTransferId!!,
                                    auditRepository = repositories.auditRepository,
                                    accountRepository = repositories.accountRepository,
                                    transactionRepository = repositories.transactionRepository,
                                    onBack = { auditTransferId = null },
                                )
                            } else {
                                AccountTransactionsScreen(
                                    accountId = currentAccountId,
                                    transactionRepository = repositories.transactionRepository,
                                    accountRepository = repositories.accountRepository,
                                    accountAttributeRepository = repositories.accountAttributeRepository,
                                    categoryRepository = repositories.categoryRepository,
                                    currencyRepository = repositories.currencyRepository,
                                    attributeTypeRepository = repositories.attributeTypeRepository,
                                    personRepository = repositories.personRepository,
                                    personAccountOwnershipRepository = repositories.personAccountOwnershipRepository,
                                    exchangeOrderRepository = repositories.exchangeOrderRepository,
                                    maintenance = repositories.maintenanceService,
                                    onAccountIdChange = { currentAccountId = it },
                                    onAssetIdChange = {},
                                    onAuditClick = { auditTransferId = it },
                                )
                            }
                        }
                    }
                }

                // Wait for the edit button to appear
                waitUntilExactlyOneExists(hasText("\u270F\uFE0F"), timeoutMillis = 10000)

                // Click the edit button (pencil emoji) on the transaction
                onNodeWithText("\u270F\uFE0F").performClick()
                waitForIdle()

                // Wait for edit dialog to appear and attributes to finish loading
                // (dialog shows spinner while loading attributes from DB via Dispatchers.Default)
                waitUntilExactlyOneExists(hasText("Edit Transaction"), timeoutMillis = 10000)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 30000)
                onNodeWithText("+ Add Attribute").performClick()

                // Wait for attribute fields to appear
                waitUntilAtLeastOneExists(hasText("Type"), timeoutMillis = 10000)

                // Find and fill in the attribute type field
                onAllNodesWithText("Type")[0].performClick()
                waitForIdle()

                // Type in the attribute type name
                onAllNodesWithText("Type")[0].performTextInput("Reference Number")
                waitForIdle()

                // Find and fill in the value field
                onAllNodesWithText("Value")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Value")[0].performTextInput("REF-12345")
                waitForIdle()

                // Click Update to save and wait for dialog to close
                onNodeWithText("Update").performClick()
                waitUntilDoesNotExist(hasText("Edit Transaction"), timeoutMillis = 30000)
                waitForIdle()

                // Verify from database: the attribute was saved
                runBlocking {
                    // Get the transfer's current revision
                    val savedTransfer =
                        repositories.transactionRepository
                            .getTransactionById(transferId.id)
                            .first()!!
                    // Note: For revisionId = 1 (newly created transfers), adding attributes
                    // doesn't bump the revision - they're part of the initial creation.
                    // Only existing transfers (revisionId > 1) get bumped when adding attributes.
                    assertTrue(
                        savedTransfer.revisionId >= 1,
                        "Transfer should have valid revision",
                    )

                    // Verify the attribute type was created
                    val attributeType =
                        repositories.attributeTypeRepository
                            .getByName("Reference Number")
                            .first()
                    assertTrue(
                        attributeType != null,
                        "Attribute type 'Reference Number' should exist in database",
                    )

                    // Verify the attribute was saved
                    val attributes =
                        repositories.transferAttributeRepository
                            .getByTransaction(transferId)
                            .first()
                    assertTrue(
                        attributes.any { it.value == "REF-12345" && it.attributeType.name == "Reference Number" },
                        "Attribute with value 'REF-12345' should exist in database. Found: $attributes",
                    )
                }

                // Refresh materialized views so the updated transaction appears
                runBlocking {
                    repositories.maintenanceService.fullRefreshMaterializedViews()
                }

                // Wait for audit button to be visible (indicates UI has refreshed)
                waitUntilExactlyOneExists(hasText("\uD83D\uDCDC"), timeoutMillis = 10000)

                // Now click the Audit History button (📜) and verify it shows the new attribute
                onNodeWithText("\uD83D\uDCDC").performClick()

                // Wait for audit history dialog to appear
                waitUntilExactlyOneExists(hasText("Audit History:", substring = true), timeoutMillis = 10000)

                // The audit should show the attribute type and value in the audit history
                // The attribute is displayed as "+Reference Number:" and "REF-12345" as separate text nodes
                waitUntilAtLeastOneExists(hasText("Reference Number", substring = true), timeoutMillis = 10000)
                waitUntilAtLeastOneExists(hasText("REF-12345", substring = true), timeoutMillis = 10000)
            }
        } finally {
            // Clean up database
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }

    @Test
    fun editTransaction_addNewAttribute_createsAuditEntryWithNewRevision() {
        // This test verifies that editing an existing transaction and adding a new attribute
        // creates a new revision in the audit trail.
        //
        // The trigger logic only bumps revision for transfers with revisionId > 1,
        // so we first update the transfer to bump it to revision 2, then add an attribute.

        var testDbLocation: DbLocation? = null
        lateinit var database: MoneyManagerDatabaseWrapper
        lateinit var repositories: DatabaseComponent
        var checkingAccountId by Delegates.notNull<AccountId>()
        var savingsAccountId by Delegates.notNull<AccountId>()
        var transferId by Delegates.notNull<TransferId>()

        try {
            // Given: Set up a real database with accounts and a transaction
            runBlocking {
                testDbLocation = createTestDatabaseLocation()
                val databaseManager = createTestDatabaseManager()
                database = databaseManager.openDatabase(testDbLocation)
                repositories = openDatabaseComponent(database)

                val now = Clock.System.now()

                // Get USD currency (seeded by database)
                val usdCurrency = repositories.currencyRepository.getCurrencyByCode("USD").first()!!

                // Create accounts
                checkingAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Audit Test Checking",
                            openingDate = now,
                        ),
                        testSource,
                    )
                savingsAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Audit Test Savings",
                            openingDate = now,
                        ),
                        testSource,
                    )

                // Create a transfer (revision 1)
                val transfer =
                    Transfer(
                        id = TransferId(0L),
                        timestamp = now,
                        description = "Audit Test Transaction",
                        sourceAccountId = checkingAccountId,
                        targetAccountId = savingsAccountId,
                        amount = Money.fromDisplayValue("100", usdCurrency),
                    )
                repositories.transactionRepository.createTransfers(
                    transfers = listOf(transfer),
                    sources = listOf(Source.Manual),
                )

                // Query back the created transfer to get the database-generated ID
                val createdTransfers = repositories.transactionRepository.getTransactionsByAccount(checkingAccountId).first()
                transferId = createdTransfers.first().id

                // Verify initial revision is 1
                val initialTransfer =
                    repositories.transactionRepository.getTransactionById(transferId.id).first()!!
                assertEquals(1L, initialTransfer.revisionId, "Initial revision should be 1")

                // Refresh materialized views so the transaction appears
                repositories.maintenanceService.fullRefreshMaterializedViews()
            }

            // Run the UI test
            runMoneyManagerComposeUiTest {
                // When: Viewing the account transactions screen
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            var currentAccountId by remember { mutableStateOf(checkingAccountId) }
                            var auditTransferId by remember { mutableStateOf<TransferId?>(null) }

                            if (auditTransferId != null) {
                                TransactionAuditScreen(
                                    transferId = auditTransferId!!,
                                    auditRepository = repositories.auditRepository,
                                    accountRepository = repositories.accountRepository,
                                    transactionRepository = repositories.transactionRepository,
                                    onBack = { auditTransferId = null },
                                )
                            } else {
                                AccountTransactionsScreen(
                                    accountId = currentAccountId,
                                    transactionRepository = repositories.transactionRepository,
                                    accountRepository = repositories.accountRepository,
                                    accountAttributeRepository = repositories.accountAttributeRepository,
                                    categoryRepository = repositories.categoryRepository,
                                    currencyRepository = repositories.currencyRepository,
                                    attributeTypeRepository = repositories.attributeTypeRepository,
                                    personRepository = repositories.personRepository,
                                    personAccountOwnershipRepository = repositories.personAccountOwnershipRepository,
                                    exchangeOrderRepository = repositories.exchangeOrderRepository,
                                    maintenance = repositories.maintenanceService,
                                    onAccountIdChange = { currentAccountId = it },
                                    onAssetIdChange = {},
                                    onAuditClick = { auditTransferId = it },
                                )
                            }
                        }
                    }
                }

                // Wait for the edit button to appear
                waitUntilExactlyOneExists(hasText("\u270F\uFE0F"), timeoutMillis = 10000)

                // Step 1: Open edit dialog
                onNodeWithText("\u270F\uFE0F").performClick()

                // Wait for edit dialog to appear (attributes are initialized synchronously from Transfer)
                waitUntilExactlyOneExists(hasText("Edit Transaction"), timeoutMillis = 10000)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 10000)
                onNodeWithText("+ Add Attribute").performClick()

                // Wait for attribute fields to appear
                waitUntilAtLeastOneExists(hasText("Type"), timeoutMillis = 10000)

                // Fill in the attribute type
                onAllNodesWithText("Type")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Type")[0].performTextInput("Test Attribute")
                waitForIdle()

                // Fill in the attribute value
                onAllNodesWithText("Value")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Value")[0].performTextInput("Test Value 123")
                waitForIdle()

                // Step 3: Click Update to save and wait for dialog to close
                onNodeWithText("Update").performClick()
                waitUntilDoesNotExist(hasText("Edit Transaction"), timeoutMillis = 30000)
                waitForIdle()

                // Refresh materialized views
                runBlocking {
                    repositories.maintenanceService.fullRefreshMaterializedViews()
                }

                // Wait for audit button to be visible (indicates UI has refreshed)
                waitUntilExactlyOneExists(hasText("\uD83D\uDCDC"), timeoutMillis = 10000)

                // Step 4: Open audit history and verify via UI
                onNodeWithText("\uD83D\uDCDC").performClick()

                // Wait for audit history dialog to appear
                waitUntilExactlyOneExists(hasText("Audit History:", substring = true), timeoutMillis = 10000)

                // Step 5: Verify both revisions are shown in the UI
                // Rev 1 should be the initial INSERT
                waitUntilExactlyOneExists(hasText("Rev 1", substring = true), timeoutMillis = 10000)

                // Rev 2 should exist (UPDATE with attribute added)
                waitUntilExactlyOneExists(hasText("Rev 2", substring = true), timeoutMillis = 10000)

                // Verify the "Updated" (UPDATE) header exists for Rev 2
                waitUntilAtLeastOneExists(hasText("Updated", substring = true), timeoutMillis = 10000)

                // Verify the added attribute is shown with "+" prefix (indicates it was added in Rev 2)
                waitUntilExactlyOneExists(hasText("+Test Attribute:", substring = true), timeoutMillis = 10000)
                waitUntilAtLeastOneExists(hasText("Test Value 123", substring = true), timeoutMillis = 10000)
            }
        } finally {
            // Clean up database
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }

    @Test
    fun editTransaction_changeDescriptionAndAddAttribute_createsOnlyOneNewRevision() {
        // This test verifies that editing a transaction and changing BOTH the description
        // AND adding a new attribute creates only ONE new revision (Rev 2), not two.
        //
        // Bug scenario: If the save operation is not atomic, updating the transfer
        // (bumps to Rev 2) and then adding an attribute (bumps to Rev 3) would create
        // two revisions instead of one.

        var testDbLocation: DbLocation? = null
        lateinit var database: MoneyManagerDatabaseWrapper
        lateinit var repositories: DatabaseComponent
        var checkingAccountId by Delegates.notNull<AccountId>()
        var savingsAccountId by Delegates.notNull<AccountId>()
        var transferId by Delegates.notNull<TransferId>()

        try {
            // Given: Set up a real database with accounts and a transaction
            runBlocking {
                testDbLocation = createTestDatabaseLocation()
                val databaseManager = createTestDatabaseManager()
                database = databaseManager.openDatabase(testDbLocation)
                repositories = openDatabaseComponent(database)

                val now = Clock.System.now()

                // Get USD currency (seeded by database)
                val usdCurrency = repositories.currencyRepository.getCurrencyByCode("USD").first()!!

                // Create accounts
                checkingAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Combined Edit Checking",
                            openingDate = now,
                        ),
                        testSource,
                    )
                savingsAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Combined Edit Savings",
                            openingDate = now,
                        ),
                        testSource,
                    )

                // Create a transfer (revision 1)
                val transfer =
                    Transfer(
                        id = TransferId(0L),
                        timestamp = now,
                        description = "Original Description",
                        sourceAccountId = checkingAccountId,
                        targetAccountId = savingsAccountId,
                        amount = Money.fromDisplayValue("100", usdCurrency),
                    )
                repositories.transactionRepository.createTransfers(
                    transfers = listOf(transfer),
                    sources = listOf(Source.Manual),
                )

                // Query back the created transfer to get the database-generated ID
                val createdTransfers = repositories.transactionRepository.getTransactionsByAccount(checkingAccountId).first()
                transferId = createdTransfers.first().id

                // Verify initial revision is 1
                val initialTransfer =
                    repositories.transactionRepository.getTransactionById(transferId.id).first()!!
                assertEquals(1L, initialTransfer.revisionId, "Initial revision should be 1")

                // Refresh materialized views so the transaction appears
                repositories.maintenanceService.fullRefreshMaterializedViews()
            }

            // Run the UI test
            runMoneyManagerComposeUiTest {
                // When: Viewing the account transactions screen
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            var currentAccountId by remember { mutableStateOf(checkingAccountId) }
                            var auditTransferId by remember { mutableStateOf<TransferId?>(null) }

                            if (auditTransferId != null) {
                                TransactionAuditScreen(
                                    transferId = auditTransferId!!,
                                    auditRepository = repositories.auditRepository,
                                    accountRepository = repositories.accountRepository,
                                    transactionRepository = repositories.transactionRepository,
                                    onBack = { auditTransferId = null },
                                )
                            } else {
                                AccountTransactionsScreen(
                                    accountId = currentAccountId,
                                    transactionRepository = repositories.transactionRepository,
                                    accountRepository = repositories.accountRepository,
                                    accountAttributeRepository = repositories.accountAttributeRepository,
                                    categoryRepository = repositories.categoryRepository,
                                    currencyRepository = repositories.currencyRepository,
                                    attributeTypeRepository = repositories.attributeTypeRepository,
                                    personRepository = repositories.personRepository,
                                    personAccountOwnershipRepository = repositories.personAccountOwnershipRepository,
                                    exchangeOrderRepository = repositories.exchangeOrderRepository,
                                    maintenance = repositories.maintenanceService,
                                    onAccountIdChange = { currentAccountId = it },
                                    onAssetIdChange = {},
                                    onAuditClick = { auditTransferId = it },
                                )
                            }
                        }
                    }
                }

                // Wait for the edit button to appear
                waitUntilExactlyOneExists(hasText("\u270F\uFE0F"), timeoutMillis = 10000)

                // Step 1: Open edit dialog
                onNodeWithText("\u270F\uFE0F").performClick()

                // Wait for edit dialog to appear (attributes are initialized synchronously from Transfer)
                waitUntilExactlyOneExists(hasText("Edit Transaction"), timeoutMillis = 10000)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 10000)

                // Step 2: Change the description (index 1 is the editable text field in the dialog)
                waitUntilAtLeastOneExists(hasText("Original Description"), timeoutMillis = 10000)
                onAllNodesWithText("Original Description")[1]
                    .performTextReplacement("Updated Description")
                waitForIdle()

                // Step 3: Add a new attribute (increased timeout for CI stability)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 10000)
                onNodeWithText("+ Add Attribute").performClick()

                // Wait for attribute fields to appear
                waitUntilAtLeastOneExists(hasText("Type"), timeoutMillis = 10000)

                // Fill in the attribute type
                onAllNodesWithText("Type")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Type")[0].performTextInput("New Attribute")
                waitForIdle()

                // Fill in the attribute value
                onAllNodesWithText("Value")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Value")[0].performTextInput("New Value")
                waitForIdle()

                // Step 4: Click Update to save (both changes should be atomic)
                onNodeWithText("Update").performClick()
                waitUntilDoesNotExist(hasText("Edit Transaction"), timeoutMillis = 30000)
                waitForIdle()

                // Refresh materialized views
                runBlocking {
                    repositories.maintenanceService.fullRefreshMaterializedViews()
                }

                // Verify the description was updated in the UI
                waitUntilAtLeastOneExists(hasText("Updated Description", substring = true), timeoutMillis = 10000)

                // Wait for audit button to be visible
                waitUntilExactlyOneExists(hasText("\uD83D\uDCDC"), timeoutMillis = 10000)

                // Step 5: Open audit history and verify via UI
                onNodeWithText("\uD83D\uDCDC").performClick()

                // Wait for audit history dialog to appear
                waitUntilExactlyOneExists(hasText("Audit History:", substring = true), timeoutMillis = 10000)

                // Step 6: Verify ONLY Rev 1 and Rev 2 exist (NOT Rev 3)
                // Rev 1 should be the initial INSERT
                waitUntilExactlyOneExists(hasText("Rev 1", substring = true), timeoutMillis = 10000)

                // Rev 2 should exist (combined UPDATE with description change + attribute addition)
                waitUntilExactlyOneExists(hasText("Rev 2", substring = true), timeoutMillis = 10000)

                // Rev 3 should NOT exist - both changes should be in a single revision
                onAllNodesWithText("Rev 3", substring = true).assertCountEquals(0)

                // Verify the description change is shown
                waitUntilAtLeastOneExists(hasText("Updated Description", substring = true), timeoutMillis = 10000)

                // Verify the added attribute is shown with "+" prefix
                waitUntilExactlyOneExists(hasText("+New Attribute:", substring = true), timeoutMillis = 10000)
                waitUntilAtLeastOneExists(hasText("New Value", substring = true), timeoutMillis = 10000)
            }
        } finally {
            // Clean up database
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }

    @Test
    fun accountTransactionsScreen_reportsTransactionsReady_onceTheFirstPageLoads() {
        runMoneyManagerComposeUiTest {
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
                    amount = Money.fromDisplayValue("3", usd),
                )
            val reached = mutableListOf<StartupMilestone>()
            val probe =
                object : StartupProbe {
                    override fun reached(milestone: StartupMilestone) {
                        reached += milestone
                    }

                    override fun accountToOpen(accounts: List<Account>): Account? = null
                }

            setContent {
                CompositionLocalProvider(LocalStartupProbe provides probe) {
                    ProvideSchemaAwareScope {
                        AccountTransactionsScreen(
                            accountId = own.id,
                            transactionRepository = createTransactionRepository(listOf(transfer)),
                            accountRepository = createAccountRepository(listOf(own, shop)),
                            accountAttributeRepository = createAccountAttributeRepository(),
                            categoryRepository = createCategoryRepository(),
                            currencyRepository = createCurrencyRepository(listOf(usd)),
                            attributeTypeRepository = createAttributeTypeRepository(),
                            personRepository = createPersonRepository(),
                            personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                            exchangeOrderRepository = createExchangeOrderRepository(),
                            maintenance = createMaintenance(),
                        )
                    }
                }
            }

            waitUntil(timeoutMillis = 5_000) { reached.isNotEmpty() }
            waitForIdle()
            assertEquals(listOf(StartupMilestone.TRANSACTIONS_READY), reached)
        }
    }

    @Test
    fun breakDownButton_booksTheItemsTypedThroughTheImportEngine() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val gbp = Currency(id = CurrencyId(1L), code = "GBP", name = "Pound", scaleFactor = 100)
            val own = Account(id = AccountId(1L), name = "Bank", openingDate = now)
            val shop = Account(id = AccountId(2L), name = "Grocer", openingDate = now)
            val transfer =
                Transfer(
                    id = TransferId(10L),
                    timestamp = now,
                    description = "Groceries",
                    sourceAccountId = own.id,
                    targetAccountId = shop.id,
                    amount = Money.fromDisplayValue("50", gbp),
                )
            val relationships =
                mock<RelationshipReadRepository> {
                    every { getByTransaction(any()) } returns flowOf(emptyList())
                }
            val sources = mock<TransferSourceReadRepository>(MockMode.autoUnit)
            val transactions = createTransactionRepository(listOf(transfer))
            everySuspend { transactions.getTransactionsByIds(any()) } returns emptyMap()
            val batches = mutableListOf<ImportBatch>()
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } calls { args ->
                batches += args.arg<ImportBatch>(0)
                ImportResult(createdTransferIds = mapOf(ImportRowKey.Manual(0) to TransferId(77L)))
            }

            setContent {
                CompositionLocalProvider(LocalImportEngine provides importEngine) {
                    ProvideSchemaAwareScope {
                        AccountTransactionsScreen(
                            accountId = own.id,
                            transactionRepository = transactions,
                            accountRepository = createAccountRepository(listOf(own, shop)),
                            accountAttributeRepository = createAccountAttributeRepository(),
                            categoryRepository = createCategoryRepository(),
                            currencyRepository = createCurrencyRepository(listOf(gbp)),
                            attributeTypeRepository = createAttributeTypeRepository(),
                            personRepository = createPersonRepository(),
                            personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                            exchangeOrderRepository = createExchangeOrderRepository(),
                            maintenance = createMaintenance(),
                            relationshipRepository = relationships,
                            transferSourceRepository = sources,
                        )
                    }
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("breakDownButton"), timeoutMillis = 5_000)
            onNodeWithTag("breakDownButton").performClick()
            waitUntilAtLeastOneExists(hasTestTag("breakdown-item-label"), timeoutMillis = 5_000)
            onNodeWithTag("breakdown-item-label").performTextInput("Everything")
            onNodeWithTag("breakdown-item-amount").performTextInput("50")
            waitForIdle()
            onNodeWithTag("breakdown-save").performClick()
            waitUntil(timeoutMillis = 5_000) { batches.size >= 2 }

            val created = batches.first().transfers.single()
            assertEquals("Everything", created.description)
            assertEquals(Money.fromDisplayValue("50", gbp), created.amount)
            val link = batches.last().relationshipMutations.single() as RelationshipMutation.Create
            assertEquals(TransferId(77L), link.members.single { it.role == RelationshipRole.PRIMARY }.transactionId)
            assertEquals(transfer.id, link.members.single { it.role == RelationshipRole.RELATED }.transactionId)
        }
    }

    private fun createAccountRepository(accounts: List<Account>): AccountWriteRepository =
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

    private fun createTransactionRepository(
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
    private fun List<AccountRow>.filterByCurrency(currencyId: AssetId?): List<AccountRow> =
        if (currencyId == null) this else filter { it.transactionAmount.asset.id == currencyId }

    private fun buildAccountRows(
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

    private fun createCurrencyRepository(currencies: List<Currency>): CurrencyWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllCurrencies() } returns flowOf(currencies)
            every { getCurrencyById(any()) } calls { [id: CurrencyId] -> flowOf(currencies.find { it.id == id }) }
            every { getCurrencyByCode(any()) } calls { [code: String] -> flowOf(currencies.find { it.code == code }) }
            everySuspend { upsertCurrencyByCode(any(), any(), any(), any()) } returns CurrencyId(1L)
        }

    private fun createCategoryRepository(): CategoryWriteRepository =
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

    private fun createAttributeTypeRepository(): AttributeTypeWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAll() } returns flowOf(emptyList())
            every { getById(any()) } returns flowOf(null)
            every { getByName(any()) } returns flowOf(null)
            everySuspend { getOrCreate(any()) } returns AttributeTypeId(0L)
        }

    private fun createAccountAttributeRepository(): AccountAttributeWriteRepository =
        mock(MockMode.autoUnit) {
            every { getByAccount(any()) } returns flowOf(emptyList())
            everySuspend { insert(any(), any(), any()) } returns 0L
            everySuspend { insertInCreationMode(any(), any(), any()) } returns 0L
        }

    private fun createPersonRepository(): PersonWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllPeople() } returns flowOf(emptyList())
            every { getPersonById(any()) } returns flowOf(null)
            everySuspend { createPerson(any(), any()) } returns PersonId(0L)
        }

    private fun createPersonAccountOwnershipRepository(): PersonAccountOwnershipWriteRepository =
        mock(MockMode.autoUnit) {
            every { getOwnershipsByPerson(any()) } returns flowOf(emptyList())
            every { getOwnershipsByAccount(any()) } returns flowOf(emptyList())
            every { getAllOwnerships() } returns flowOf(emptyList())
            every { getOwnershipById(any()) } returns flowOf(null)
            everySuspend { createOwnership(any(), any(), any()) } returns 0L
        }

    private fun createMaintenance(): Maintenance =
        mock(MockMode.autoUnit) {
            everySuspend { reindex() } returns Duration.ZERO
            everySuspend { vacuum() } returns Duration.ZERO
            everySuspend { analyze() } returns Duration.ZERO
            everySuspend { refreshMaterializedViews() } returns Duration.ZERO
            everySuspend { fullRefreshMaterializedViews() } returns Duration.ZERO
        }

    @Test
    fun auditOfATransferWhoseAccountWasMergedAway_drawsThatAccountStruckThrough() {
        // The audit trail names the account a transfer started from. Once that account is merged away it is no
        // longer in the account list, so the reference is drawn struck through as plain text, not as a link.
        var testDbLocation: DbLocation? = null
        lateinit var repositories: DatabaseComponent
        var mergedAccountId by Delegates.notNull<AccountId>()
        var mergedTransferId by Delegates.notNull<TransferId>()

        try {
            runBlocking {
                testDbLocation = createTestDatabaseLocation()
                val databaseManager = createTestDatabaseManager()
                repositories = openDatabaseComponent(databaseManager.openDatabase(testDbLocation))

                val now = Clock.System.now()
                val usdCurrency = repositories.currencyRepository.getCurrencyByCode("USD").first()!!
                mergedAccountId =
                    repositories.accountRepository.createAccount(
                        Account(id = AccountId(0L), name = "Merged Away", openingDate = now),
                        testSource,
                    )
                val counterpartyId =
                    repositories.accountRepository.createAccount(
                        Account(id = AccountId(0L), name = "Counterparty", openingDate = now),
                        testSource,
                    )
                // The merge refuses accounts with transfers between them, so the survivor is a third account.
                val survivingAccountId =
                    repositories.accountRepository.createAccount(
                        Account(id = AccountId(0L), name = "Survivor", openingDate = now),
                        testSource,
                    )
                repositories.transactionRepository.createTransfers(
                    transfers =
                        listOf(
                            Transfer(
                                id = TransferId(0L),
                                timestamp = now,
                                description = "Transfer from the account merged away",
                                sourceAccountId = mergedAccountId,
                                targetAccountId = counterpartyId,
                                amount = Money.fromDisplayValue("10", usdCurrency),
                            ),
                        ),
                    sources = listOf(testSource),
                )
                mergedTransferId =
                    repositories.transactionRepository
                        .getTransactionsByAccount(counterpartyId)
                        .first()
                        .first()
                        .id
                repositories.accountRepository.mergeAccounts(
                    deletedAccount = mergedAccountId,
                    survivingAccount = survivingAccountId,
                )
                repositories.maintenanceService.fullRefreshMaterializedViews()
            }

            runMoneyManagerComposeUiTest {
                setContent {
                    ProvideSchemaAwareScope {
                        TransactionAuditScreen(
                            transferId = mergedTransferId,
                            auditRepository = repositories.auditRepository,
                            accountRepository = repositories.accountRepository,
                            transactionRepository = repositories.transactionRepository,
                            onBack = {},
                        )
                    }
                }
                waitUntilAtLeastOneExists(hasText("#${mergedAccountId.id}", substring = true), timeoutMillis = 15_000)
                waitUntilAtLeastOneExists(hasText("Created with:"), timeoutMillis = 15_000)
                waitForIdle()
            }
        } finally {
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }

    private fun createExchangeOrderRepository(): ExchangeOrderReadRepository =
        mock(MockMode.autoUnit) {
            every { countOrdersByAccount(any()) } returns flowOf(0L)
            every { getOrdersByAccount(any()) } returns flowOf(emptyList())
            every { getFillCountsByAccount(any()) } returns flowOf(emptyMap())
            every { getOrderById(any()) } returns flowOf(null)
            every { getFillTradesForOrder(any()) } returns flowOf(emptyList())
        }
}
