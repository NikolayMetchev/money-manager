package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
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
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.properties.Delegates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
internal class TransactionScreenActionsTest : AccountTransactionsScreenFixture() {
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
                waitForIdle()
            }
        } finally {
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }
}
