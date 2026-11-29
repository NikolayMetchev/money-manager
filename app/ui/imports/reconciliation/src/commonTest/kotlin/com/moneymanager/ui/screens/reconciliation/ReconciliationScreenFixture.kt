@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.reconciliation.LegTransactionKind
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.ReconciliationReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.tasks.TaskManager
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.ReconciliationFocusState
import com.moneymanager.ui.tasks.LocalTaskManager
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Instant

/** The schema-aware scope the screen needs, and the task manager an app-level host would provide. */
@Composable
internal fun provideScreenScopes(content: @Composable () -> Unit) {
    val tasks = remember { TaskManager(CoroutineScope(Dispatchers.Default)) }
    CompositionLocalProvider(LocalTaskManager provides tasks) { ProvideSchemaAwareScope(content) }
}

/** The reconciliation screen shown over one Koinly wallet linked to Binance, with mocked repositories, for its UI tests. */
abstract class ReconciliationScreenFixture {
    protected val epoch = Instant.fromEpochMilliseconds(0)
    protected val koinly = ReconciliationSource("Koinly", listOf("Koinly"), linkableAccountPrefix = "Koinly · ")

    protected fun reconciliationRepository(
        sources: List<ReconciliationSource>,
        shadowAccounts: List<ShadowAccount> = emptyList(),
        links: Flow<List<ReconciliationLink>> = flowOf(emptyList()),
        legs: (Collection<AccountId>) -> List<ReconciliationLeg> = { emptyList() },
    ): ReconciliationReadRepository =
        mock {
            every { getSources() } returns flowOf(sources)
            every { getShadowAccounts() } returns flowOf(shadowAccounts)
            every { getLinks() } returns links
            everySuspend { getLegs(any()) } calls { (ids: Collection<AccountId>) -> legs(ids) }
        }

    protected val transactionRepository: TransactionReadRepository = mock()

    protected fun accountRepository(accounts: List<Account>): AccountReadRepository =
        mock {
            every { getAllAccounts() } returns flowOf(accounts)
            everySuspend { getAccountIdsByAttribute(any(), any()) } returns emptySet()
        }

    protected fun importEngine(onImport: suspend (ImportBatch) -> ImportResult): ImportEngine =
        mock {
            val writes = MutableStateFlow(0L)
            every { writeVersion } returns writes
            everySuspend { import(any(), any(), any()) } calls { (batch: ImportBatch) ->
                onImport(batch).also { writes.value += 1 }
            }
        }

    protected val categoryRepository: CategoryReadRepository =
        mock { every { getAllCategories() } returns flowOf(emptyList()) }

    protected val personRepository: PersonReadRepository =
        mock { every { getAllPeople() } returns flowOf(emptyList()) }

    protected val ada = CryptoAsset(id = CryptoId(1), code = "ADA", name = "Cardano")
    protected val eth = CryptoAsset(id = CryptoId(2), code = "ETH", name = "Ether")
    protected val t0 = Instant.parse("2024-01-10T12:00:00Z")
    protected val wallet = ShadowAccount(AccountId(100), "Koinly · Binance", "Koinly")
    protected val binance = AccountId(1)

    // A real account no wallet is linked to: where a person may send a copy's side no link decides.
    protected val bank = AccountId(2)

    protected fun leg(
        id: Long,
        account: AccountId,
        amount: String,
        at: Instant,
        trade: Boolean = false,
        matchIds: Set<Long> = emptySet(),
    ) = ReconciliationLeg(
        transactionId = id,
        kind = if (trade) LegTransactionKind.TRADE else LegTransactionKind.TRANSFER,
        timestamp = at,
        description = "leg $id",
        accountId = account,
        counterpartyAccountId = if (trade) null else AccountId(999),
        amount = Money.fromDisplayValue(BigDecimal(amount), ada),
        matchIds = matchIds,
    )

    /** Shows the screen over one linked Binance wallet and records every batch the engine gets. */
    protected fun ComposeUiTest.showLegs(
        sourceLegs: List<ReconciliationLeg>,
        realLegs: List<ReconciliationLeg>,
        opened: MutableList<ReconciliationLeg> = mutableListOf(),
        openedSources: MutableList<ReconciliationLeg> = mutableListOf(),
        focus: ReconciliationFocusState = ReconciliationFocusState(),
    ): List<ImportBatch> {
        val batches = mutableListOf<ImportBatch>()
        val engine =
            importEngine { batch ->
                batches += batch
                ImportResult()
            }
        showLegsWith(engine, sourceLegs, realLegs, opened, openedSources, focus)
        return batches
    }

    protected fun ComposeUiTest.showLegsWith(
        engine: ImportEngine,
        sourceLegs: List<ReconciliationLeg>,
        realLegs: List<ReconciliationLeg>,
        opened: MutableList<ReconciliationLeg> = mutableListOf(),
        openedSources: MutableList<ReconciliationLeg> = mutableListOf(),
        focus: ReconciliationFocusState = ReconciliationFocusState(),
        onLoadLegs: () -> Unit = {},
    ) {
        val accounts =
            listOf(
                Account(id = binance, name = "Binance", openingDate = epoch),
                Account(id = bank, name = "Bank", openingDate = epoch),
                Account(id = wallet.accountId, name = wallet.name, openingDate = epoch),
            )
        setContent {
            CompositionLocalProvider(LocalImportEngine provides engine) {
                provideScreenScopes {
                    ReconciliationScreen(
                        reconciliationRepository =
                            reconciliationRepository(
                                listOf(koinly),
                                listOf(wallet),
                                flowOf(listOf(ReconciliationLink(wallet.accountId, binance))),
                            ) { ids ->
                                onLoadLegs()
                                if (wallet.accountId in ids) sourceLegs else realLegs
                            },
                        accountRepository = accountRepository(accounts),
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                        transactionRepository = transactionRepository,
                        onOpenLeg = { opened += it },
                        onOpenSource = { openedSources += it },
                        focus = focus,
                    )
                }
            }
        }
        waitForIdle()
    }

    /** Opens every collapsed wallet and month group of the visible tab. */
    protected fun ComposeUiTest.expandAll() {
        waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Unmatched")) }
        val collapsed = hasText("▸", substring = true) and !hasText("Linked wallets", substring = true)
        repeat(MAX_GROUPS) {
            if (!reveal(collapsed)) return
            onAllNodes(collapsed)[0].performClick()
            waitForIdle()
        }
    }

    /** Scrolls the screen's list until a node matching [matcher] is composed; false when there's none. */
    protected fun ComposeUiTest.reveal(matcher: SemanticsMatcher): Boolean =
        runCatching { onAllNodes(hasScrollAction())[0].performScrollToNode(matcher) }.isSuccess

    /** Waits until [text] is on screen: the screen reconciles off the test clock, so idling doesn't wait for it. */
    protected fun ComposeUiTest.awaitText(text: String) {
        waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    protected fun ComposeUiTest.clickText(text: String) {
        // The screen reconciles off the test clock, so idling doesn't wait for what it then shows.
        waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) {
            reveal(hasText(text)) || onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText(text).performClick()
        waitForIdle()
    }

    protected companion object {
        const val MAX_GROUPS = 20
        const val LOAD_TIMEOUT_MS = 10_000L
    }
}
