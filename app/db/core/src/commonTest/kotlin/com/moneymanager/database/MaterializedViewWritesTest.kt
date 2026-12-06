package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.read.testReads
import com.moneymanager.test.database.upsertCurrencyByCode
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/** A refresh computes every balance but writes only the rows whose values changed. */
class MaterializedViewWritesTest : DbTest() {
    @Test
    fun `a refresh writes only the rows that changed`() =
        runDbTest {
            val now = Clock.System.now()
            val source = repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Source", openingDate = now))
            val target = repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Target", openingDate = now))
            val currencyId = repositories.currencyRepository.upsertCurrencyByCode("USD", "US Dollar")
            val currency = repositories.currencyRepository.getCurrencyById(currencyId).first()!!

            fun transfer(
                hour: Int,
                amount: String,
            ) = Transfer(
                id = TransferId(0L),
                timestamp = now + hour.hours,
                description = "Transfer $hour",
                sourceAccountId = source,
                targetAccountId = target,
                amount = Money.fromDisplayValue(amount, currency),
            )
            repeat(20) { createTransfer(transfer(it, "${it + 1}")) }
            repositories.maintenanceService.refreshMaterializedViews()

            assertEquals(0, writesDuring { repositories.maintenanceService.refreshMaterializedViews() })

            createTransfer(transfer(30, "5"))
            // Two running-balance rows added, two balances changed, two pending changes cleared: none of the 40 rows
            // already there is written again.
            assertEquals(6, writesDuring { repositories.maintenanceService.refreshMaterializedViews() })
        }

    private suspend fun writesDuring(block: suspend () -> Unit): Long {
        val before = totalChanges()
        block()
        return totalChanges() - before
    }

    // The count is per connection, and a native driver reads outside a transaction on a reader connection: read it in one,
    // on the writer connection the refresh writes on.
    private suspend fun totalChanges(): Long =
        database.testReads.transactionWithResult {
            database.testReads.lookupSelectQueries
                .selectTotalChanges()
                .awaitAsOne()
        }
}
