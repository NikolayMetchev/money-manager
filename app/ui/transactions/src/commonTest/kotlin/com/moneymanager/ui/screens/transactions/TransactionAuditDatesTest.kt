@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.write.TransferEdit
import com.moneymanager.importengineapi.createTrade
import com.moneymanager.importengineapi.updateTrade
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.testSource
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class TransactionAuditDatesTest {
    private val createdAt = Instant.parse("2025-03-10T12:00:00Z")
    private val movedTo = createdAt + 3.days

    @Test
    fun aMovedTradeShowsItsDates() {
        showsAudit(listOf("Created with:", "Changed:")) { repositories, from, to ->
            val usd = repositories.currencyRepository.getCurrencyByCode("USD").first()!!
            val gbp = repositories.currencyRepository.getCurrencyByCode("GBP").first()!!
            val sold = Money.fromDisplayValue("10", usd)
            val bought = Money.fromDisplayValue("8", gbp)
            val id = repositories.importEngine.createTrade(createdAt, "Swap", from, sold, to, bought)
            val moved =
                Trade(
                    id = id,
                    timestamp = movedTo,
                    description = "Swap",
                    fromAccountId = from,
                    from = sold,
                    toAccountId = to,
                    to = bought,
                )
            repositories.importEngine.updateTrade(moved)
            // An update's audit row holds the values it replaced, so the move shows once a later edit follows it.
            repositories.importEngine.updateTrade(moved.copy(description = "Currency swap"))
            id
        }
    }

    @Test
    fun aMovedThenDeletedTransferShowsItsDates() {
        showsAudit(listOf("Created with:", "Changed:", "Deleted (final values):")) { repositories, from, to ->
            val usd = repositories.currencyRepository.getCurrencyByCode("USD").first()!!
            val transfer =
                Transfer(
                    id = TransferId(0L),
                    timestamp = createdAt,
                    description = "Rent",
                    sourceAccountId = from,
                    targetAccountId = to,
                    amount = Money.fromDisplayValue("50", usd),
                )
            val id = repositories.transactionRepository.createTransfers(listOf(transfer), sources = listOf(Source.Manual)).single()
            repositories.transactionRepository.updateTransfers(
                listOf(TransferEdit(transfer.copy(id = id, timestamp = movedTo), id, Source.Manual)),
            )
            repositories.transactionRepository.deleteTransactions(listOf(id))
            id
        }
    }

    private fun showsAudit(
        expected: List<String>,
        record: suspend (DatabaseComponent, AccountId, AccountId) -> TransactionId,
    ) {
        var location: DbLocation? = null
        try {
            val [repositories, transactionId] =
                runBlocking {
                    val dbLocation = createTestDatabaseLocation().also { location = it }
                    val repositories = openDatabaseComponent(createTestDatabaseManager().openDatabase(dbLocation))
                    val [from, to] =
                        listOf("From", "To").map { name ->
                            repositories.accountRepository.createAccount(
                                Account(id = AccountId(0L), name = name, openingDate = createdAt),
                                testSource,
                            )
                        }
                    repositories to record(repositories, from, to)
                }

            runMoneyManagerComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            TransactionAuditScreen(
                                transferId = TransferId(transactionId.id),
                                auditRepository = repositories.auditRepository,
                                accountRepository = repositories.accountRepository,
                                transactionRepository = repositories.transactionRepository,
                                onBack = {},
                            )
                        }
                    }
                }

                expected.forEach { waitUntilAtLeastOneExists(hasText(it), timeoutMillis = 10000) }
            }
        } finally {
            location?.let { deleteTestDatabase(it) }
        }
    }
}
