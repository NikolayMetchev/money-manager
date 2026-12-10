@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PendingManualEntry
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.LegAssembly
import com.moneymanager.domain.model.csvstrategy.LegGroupRule
import com.moneymanager.domain.model.reconciliation.ReconciliationFocus
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.ReconciliationReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.RelationshipMutation
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode.Companion.exactly
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** The suggestions Manual Entries offers from a reconciliation source's own records, and what taking one writes. */
class ManualEntriesScreenTest {
    private val epoch = Instant.parse("2021-05-26T19:49:05Z")

    private fun currency(
        id: Long,
        code: String,
    ) = Currency(CurrencyId(id), code = code, name = code, scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)

    private val gbp = currency(1, "GBP")
    private val btc = currency(2, "BTC")
    private val unknown = currency(3, "UNKNOWN")
    private val revolut = AccountId(1)
    private val wallet = AccountId(20)
    private val walletFees = AccountId(21)

    private fun strategy(entry: RuleAction.ManualEntry? = null): CsvImportStrategy =
        CsvImportStrategy(
            id = CsvImportStrategyId(Uuid.random()),
            name = "Exchange CSV",
            config =
                CsvStrategyConfig(
                    identificationColumns = emptySet(),
                    fieldMappings = emptyMap(),
                    rules = listOfNotNull(entry?.let { StrategyRule(conditions = emptyList(), actions = listOf(it)) }),
                    legGroups =
                        listOf(
                            LegGroupRule(
                                name = "exchange",
                                assembly = LegAssembly.Trade(acrossFiles = true, unpairedAsset = "UNKNOWN"),
                            ),
                        ),
                ),
            createdAt = epoch,
            updatedAt = epoch,
        )

    /** Records every batch and answers with an id for whatever the batch creates. */
    private class RecordingEngine : ImportEngine {
        val batches = mutableListOf<ImportBatch>()

        override suspend fun import(
            batch: ImportBatch,
            onProgress: (suspend (com.moneymanager.tasks.Progress) -> Unit)?,
            batchSize: Int,
        ): ImportResult {
            batches += batch
            return ImportResult(
                attributeTypeIds = batch.attributeTypeNames.associateWith { AttributeTypeId(7) },
                relationshipTypeIds = batch.relationshipTypeNames.associateWith { RelationshipTypeId(3) },
                createdTradeIds = batch.trades.mapIndexed { index, trade -> trade.key to TradeId(500L + index) }.toMap(),
                createdTransferIds =
                    batch.transfers
                        .mapIndexedNotNull {
                            index,
                            transfer,
                            ->
                            transfer.rowKey?.let { it to TransferId(600L + index) }
                        }.toMap(),
            )
        }
    }

    private val maintenance =
        object : Maintenance {
            override suspend fun reindex(): Duration = Duration.ZERO

            override suspend fun vacuum(): Duration = Duration.ZERO

            override suspend fun analyze(): Duration = Duration.ZERO

            override suspend fun refreshMaterializedViews(): Duration = Duration.ZERO

            override suspend fun fullRefreshMaterializedViews(): Duration = Duration.ZERO
        }

    private val strategies: (CsvImportStrategy) -> CsvImportStrategyReadRepository = { strategy ->
        mock(MockMode.autoUnit) { every { getAllStrategies() } returns flowOf(listOf(strategy)) }
    }

    private fun reconciliation(links: List<ReconciliationLink> = emptyList()): ReconciliationReadRepository =
        mock(MockMode.autoUnit) {
            every { getShadowAccounts() } returns
                flowOf(
                    listOf(
                        ShadowAccount(wallet, "Koinly · Binance", "Koinly"),
                        ShadowAccount(walletFees, "Koinly · Binance Fees", "Koinly", feeAccountFor = wallet),
                    ),
                )
            every { getLinks() } returns flowOf(links)
            everySuspend { getLegs(any()) } returns emptyList()
            every { getSources() } returns flowOf(listOf(ReconciliationSource("Koinly", listOf("Koinly CSV"), "Koinly · ")))
        }

    private val accounts: AccountReadRepository =
        mock(MockMode.autoUnit) {
            every { getAllAccounts() } returns
                flowOf(
                    listOf(
                        Account(revolut, name = "Revolut", openingDate = epoch),
                        Account(AccountId(2), name = "Binance", openingDate = epoch),
                    ),
                )
        }

    private val currencies: CurrencyReadRepository =
        mock(MockMode.autoUnit) { every { getAllCurrencies() } returns flowOf(listOf(gbp, btc, unknown)) }

    @Test
    fun `taking the suggested other side of an unnamed exchange books it and stores the match`() =
        runMoneyManagerComposeUiTest {
            val placeholder =
                Trade(
                    TradeId(1),
                    timestamp = epoch,
                    description = "Transfer to Revolut Ltd",
                    fromAccountId = revolut,
                    from = Money.fromDisplayValue("1000", gbp),
                    toAccountId = revolut,
                    to = Money.fromDisplayValue("1000", unknown),
                )
            val koinly =
                Trade(
                    TradeId(2),
                    timestamp = epoch,
                    description = "trade",
                    fromAccountId = wallet,
                    from = Money.fromDisplayValue("1000.0", gbp),
                    toAccountId = wallet,
                    to = Money.fromDisplayValue("0.1330735", btc),
                )
            val trades: TradeReadRepository =
                mock(MockMode.autoUnit) {
                    every { getPendingManualTrades(any(), any()) } returns flowOf(listOf(placeholder))
                    everySuspend { getTradesByAccountsAndDateRange(any(), any(), any()) } returns listOf(koinly)
                }
            val transactions: TransactionReadRepository =
                mock(MockMode.autoUnit) { every { getPendingManualEntries(any(), any()) } returns flowOf(emptyList()) }
            val engine = RecordingEngine()
            val cache = ManualEntrySuggestionCache()
            val opened = mutableListOf<ReconciliationLeg>()
            val focused = mutableListOf<ReconciliationFocus>()

            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides engine) {
                        ManualEntriesScreen(
                            csvImportStrategyRepository = strategies(strategy()),
                            transactionRepository = transactions,
                            tradeRepository = trades,
                            currencyRepository = currencies,
                            reconciliationRepository = reconciliation(listOf(ReconciliationLink(wallet, revolut))),
                            accountRepository = accounts,
                            suggestionCache = cache,
                            onOpenSource = { opened += it },
                            onOpenReconciliation = { focused += it },
                            maintenance = maintenance,
                            onTransactionsImported = {},
                        )
                    }
                }
            }
            waitUntilAtLeastOneExists(hasText("Koinly (Koinly · Binance) records the other side", substring = true))

            onNodeWithText("Open the Koinly file row").performClick()
            onNodeWithText("Show in Reconciliation").performClick()
            waitForIdle()
            assertEquals(listOf(koinly.id.id), opened.map { it.transactionId })
            assertEquals(listOf(ReconciliationFocus("Koinly", wallet, "2021-05", koinly.id.id)), focused)

            onNodeWithText("and match it", substring = true).performClick()
            waitUntil(timeoutMillis = 5_000) { engine.batches.any { it.relationshipMutations.isNotEmpty() } }

            val created = engine.batches.flatMap { it.trades }.single()
            assertEquals(revolut, created.fromAccountId)
            assertEquals(placeholder.from, created.fromAmount)
            assertEquals(koinly.to, created.toAmount)
            val match = engine.batches.flatMap { it.relationshipMutations }.single() as RelationshipMutation.Create
            assertEquals(setOf(500L, 2L), match.members.map { it.transactionId.id }.toSet())
        }

    @Test
    fun `reopening Manual Entries shows the suggestions found before without looking again`() =
        runMoneyManagerComposeUiTest {
            val placeholder =
                Trade(
                    TradeId(1),
                    timestamp = epoch,
                    description = "Transfer to Revolut Ltd",
                    fromAccountId = revolut,
                    from = Money.fromDisplayValue("1000", gbp),
                    toAccountId = revolut,
                    to = Money.fromDisplayValue("1000", unknown),
                )
            val koinly =
                Trade(
                    TradeId(2),
                    timestamp = epoch,
                    description = "trade",
                    fromAccountId = wallet,
                    from = Money.fromDisplayValue("1000.0", gbp),
                    toAccountId = wallet,
                    to = Money.fromDisplayValue("0.1330735", btc),
                )
            val trades: TradeReadRepository =
                mock(MockMode.autoUnit) {
                    every { getPendingManualTrades(any(), any()) } returns flowOf(listOf(placeholder))
                    everySuspend { getTradesByAccountsAndDateRange(any(), any(), any()) } returns listOf(koinly)
                }
            val transactions: TransactionReadRepository =
                mock(MockMode.autoUnit) { every { getPendingManualEntries(any(), any()) } returns flowOf(emptyList()) }
            val engine = RecordingEngine()
            val cache = ManualEntrySuggestionCache()
            var showing by mutableStateOf(true)

            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides engine) {
                        if (showing) {
                            ManualEntriesScreen(
                                csvImportStrategyRepository = strategies(strategy()),
                                transactionRepository = transactions,
                                tradeRepository = trades,
                                currencyRepository = currencies,
                                reconciliationRepository = reconciliation(listOf(ReconciliationLink(wallet, revolut))),
                                accountRepository = accounts,
                                suggestionCache = cache,
                                onOpenSource = {},
                                onOpenReconciliation = {},
                                maintenance = maintenance,
                                onTransactionsImported = {},
                            )
                        }
                    }
                }
            }
            waitUntilAtLeastOneExists(hasText("records the other side", substring = true))

            // Leave the tab and come back: the suggestions are shown from memory.
            showing = false
            waitForIdle()
            showing = true
            waitUntilAtLeastOneExists(hasText("records the other side", substring = true))

            verifySuspend(exactly(1)) { trades.getTradesByAccountsAndDateRange(any(), any(), any()) }
        }

    @Test
    fun `a bar with the step shows while the suggestions are being found and goes when they are`() =
        runMoneyManagerComposeUiTest {
            val placeholder =
                Trade(
                    TradeId(1),
                    timestamp = epoch,
                    description = "Transfer to Revolut Ltd",
                    fromAccountId = revolut,
                    from = Money.fromDisplayValue("1000", gbp),
                    toAccountId = revolut,
                    to = Money.fromDisplayValue("1000", unknown),
                )
            val koinly =
                Trade(
                    TradeId(2),
                    timestamp = epoch,
                    description = "trade",
                    fromAccountId = wallet,
                    from = Money.fromDisplayValue("1000.0", gbp),
                    toAccountId = wallet,
                    to = Money.fromDisplayValue("0.1330735", btc),
                )
            // The lookup of the sources' trades waits here, so the screen is caught part way through finding them.
            val release = CompletableDeferred<Unit>()
            val trades: TradeReadRepository =
                mock(MockMode.autoUnit) {
                    every { getPendingManualTrades(any(), any()) } returns flowOf(listOf(placeholder))
                    everySuspend { getTradesByAccountsAndDateRange(any(), any(), any()) } calls
                        {
                            release.await()
                            listOf(koinly)
                        }
                }
            val transactions: TransactionReadRepository =
                mock(MockMode.autoUnit) { every { getPendingManualEntries(any(), any()) } returns flowOf(emptyList()) }
            val engine = RecordingEngine()

            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides engine) {
                        ManualEntriesScreen(
                            csvImportStrategyRepository = strategies(strategy()),
                            transactionRepository = transactions,
                            tradeRepository = trades,
                            currencyRepository = currencies,
                            reconciliationRepository = reconciliation(listOf(ReconciliationLink(wallet, revolut))),
                            accountRepository = accounts,
                            suggestionCache = ManualEntrySuggestionCache(),
                            onOpenSource = {},
                            onOpenReconciliation = {},
                            maintenance = maintenance,
                            onTransactionsImported = {},
                        )
                    }
                }
            }
            waitUntilAtLeastOneExists(hasText("Finding suggestions from the reconciliation sources", substring = true))
            onNodeWithText("Looking for the sources' record of exchange 1 of 1", substring = true).assertExists()

            release.complete(Unit)
            waitUntilAtLeastOneExists(hasText("records the other side", substring = true))
            waitUntilDoesNotExist(hasText("Finding suggestions from the reconciliation sources", substring = true))
        }

    @Test
    fun `taking the suggested fee of a withdrawal books it and stores the match`() =
        runMoneyManagerComposeUiTest {
            val entry = RuleAction.ManualEntry(name = "Withdrawal fee", description = "Withdrawal fee", relationshipType = "fee")
            val withdrawal =
                PendingManualEntry(
                    transferId = TransferId(10),
                    timestamp = epoch,
                    description = "Withdraw",
                    sourceAccountId = AccountId(2),
                    sourceAccountName = "Binance",
                    targetAccountId = AccountId(3),
                    targetAccountName = "Binance Funding",
                    amount = Money.fromDisplayValue("0.27986608", btc),
                )
            val net =
                Transfer(
                    TransferId(11),
                    timestamp = Instant.parse("2021-05-26T19:48:36Z"),
                    description = "net",
                    sourceAccountId = wallet,
                    targetAccountId = AccountId(30),
                    amount = Money.fromDisplayValue("0.27931608", btc),
                )
            val fee =
                net.copy(
                    id = TransferId(12),
                    description = "fee",
                    targetAccountId = walletFees,
                    amount = Money.fromDisplayValue("0.00055", btc),
                )
            val transactions: TransactionReadRepository =
                mock(MockMode.autoUnit) {
                    every { getPendingManualEntries(any(), any()) } returns flowOf(listOf(withdrawal))
                    every { getTransactionsByDateRange(any(), any()) } returns flowOf(listOf(net, fee))
                }
            val trades: TradeReadRepository =
                mock(MockMode.autoUnit) { every { getPendingManualTrades(any(), any()) } returns flowOf(emptyList()) }
            val engine = RecordingEngine()
            val cache = ManualEntrySuggestionCache()
            val opened = mutableListOf<ReconciliationLeg>()
            val focused = mutableListOf<ReconciliationFocus>()

            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides engine) {
                        ManualEntriesScreen(
                            csvImportStrategyRepository = strategies(strategy(entry)),
                            transactionRepository = transactions,
                            tradeRepository = trades,
                            currencyRepository = currencies,
                            reconciliationRepository = reconciliation(),
                            accountRepository = accounts,
                            suggestionCache = cache,
                            onOpenSource = { opened += it },
                            onOpenReconciliation = { focused += it },
                            maintenance = maintenance,
                            onTransactionsImported = {},
                        )
                    }
                }
            }
            waitUntilAtLeastOneExists(hasText("Koinly (Koinly · Binance) charged", substring = true))

            onNodeWithText("Open the Koinly file row").performClick()
            waitForIdle()
            assertEquals(listOf(net.id.id), opened.map { it.transactionId })

            onNodeWithText("and match it", substring = true).performClick()
            waitUntil(timeoutMillis = 5_000) { engine.batches.flatMap { it.relationshipMutations }.size >= 2 }

            val created = engine.batches.flatMap { it.transfers }.single()
            assertEquals(fee.amount, created.amount)
            val matches = engine.batches.flatMap { it.relationshipMutations }.filterIsInstance<RelationshipMutation.Create>()
            assertTrue(matches.any { match -> match.members.map { it.transactionId.id }.toSet() == setOf(600L, 12L) })
            assertTrue(created.rowKey is ImportRowKey.Manual)
        }

    private val interest = RuleAction.ManualEntry("Interest earned", "Interest earned", "interest", counterparty = "Wise Interest")

    private val assetsFee =
        PendingManualEntry(
            transferId = TransferId(40),
            timestamp = epoch,
            description = "Assets fee 1",
            sourceAccountId = AccountId(2),
            sourceAccountName = "Wise",
            targetAccountId = AccountId(3),
            targetAccountName = "Wise Fees",
            amount = Money.fromDisplayValue("0.06", gbp),
        )

    private fun named(
        name: String,
        entry: RuleAction.ManualEntry,
    ) = strategy(entry).copy(id = CsvImportStrategyId(Uuid.random()), name = name)

    private fun pendingScreen(
        strategyList: List<CsvImportStrategy>,
        pending: PendingManualEntry,
    ): @Composable () -> Unit {
        val transactions: TransactionReadRepository =
            mock(MockMode.autoUnit) { every { getPendingManualEntries(any(), any()) } returns flowOf(listOf(pending)) }
        val trades: TradeReadRepository =
            mock(MockMode.autoUnit) { every { getPendingManualTrades(any(), any()) } returns flowOf(emptyList()) }
        val repository: CsvImportStrategyReadRepository =
            mock(MockMode.autoUnit) { every { getAllStrategies() } returns flowOf(strategyList) }
        return {
            ProvideSchemaAwareScope {
                CompositionLocalProvider(LocalImportEngine provides RecordingEngine()) {
                    ManualEntriesScreen(
                        csvImportStrategyRepository = repository,
                        transactionRepository = transactions,
                        tradeRepository = trades,
                        currencyRepository = currencies,
                        reconciliationRepository = reconciliation(),
                        accountRepository = accounts,
                        suggestionCache = ManualEntrySuggestionCache(),
                        onOpenSource = {},
                        onOpenReconciliation = {},
                        maintenance = maintenance,
                        onTransactionsImported = {},
                    )
                }
            }
        }
    }

    @Test
    fun `strategies asking for one entry the same way list its records once`() =
        runMoneyManagerComposeUiTest {
            setContent(pendingScreen(listOf(named("Wise CSV", interest), named("Wise Statement CSV", interest)), assetsFee))

            waitUntilAtLeastOneExists(hasText("Wise CSV, Wise Statement CSV — Interest earned"))
            assertEquals(1, onAllNodesWithText("Assets fee 1", substring = true).fetchSemanticsNodes().size)
            onNodeWithText("Amount (GBP)").assertExists()
        }

    @Test
    fun `rules disagreeing about one entry name show the conflict and take no amounts`() =
        runMoneyManagerComposeUiTest {
            setContent(
                pendingScreen(
                    listOf(named("Wise CSV", interest), named("Other CSV", interest.copy(counterparty = "TransferWise"))),
                    assetsFee,
                ),
            )

            waitUntilAtLeastOneExists(hasText("Wise CSV, Other CSV — Interest earned"))
            onNodeWithText("1 waiting, but the rules", substring = true).assertExists()
            onNodeWithText("""• described "Interest earned", against "Wise Interest"""").assertExists()
            onNodeWithText("""• described "Interest earned", against "TransferWise"""").assertExists()
            onNodeWithText("Amount (GBP)").assertDoesNotExist()
            onNodeWithText("Create", substring = true).assertDoesNotExist()
        }
}
