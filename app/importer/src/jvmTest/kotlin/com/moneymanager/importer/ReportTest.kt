package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Unread
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.PaymentCounts
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReportTest {
    @Test
    fun `a preview says what its payments are and which sources caused them`() =
        runTest {
            withInMemoryLedger { database ->
                val monzo = file("Monzo", "Marcus", "-25")
                val marcus = file("Marcus", "Monzo", "25")

                val report = database.previewRequest(ImportRequest(listOf(monzo, marcus), TIME)).report

                val payment = report.differences.single()
                assertNull(payment.before)
                val made = checkNotNull(payment.after)
                assertEquals("2026-12-01", made.date)
                assertEquals("Transfer", made.description)
                assertEquals(
                    mapOf("Marcus" to BigDecimal("25"), "Monzo" to BigDecimal("-25")),
                    made.amounts.associate { it.account to it.amount },
                )
                assertEquals(listOf(SourceKey("Marcus"), SourceKey("Monzo")), payment.causedBy)
                assertEquals(1, report.paymentsInSeveral)
                assertEquals(listOf(PaymentCounts(added = 1), PaymentCounts(added = 1)), report.sources.map { it.payments })
                val account = report.newAccounts.single { it.name == "Monzo" }
                assertEquals(listOf(SourceKey("Monzo")), account.statementOf)
                assertEquals(listOf(SourceKey("Marcus"), SourceKey("Monzo")), account.namedBy)
                assertEquals(1, account.payments)
                assertEquals(listOf("Marcus", "Monzo"), report.statementAccounts.map { it.name })
                val balance =
                    report.statementAccounts
                        .single { it.name == "Monzo" }
                        .balances
                        .single()
                assertEquals(BigDecimal.ZERO to BigDecimal("-25"), balance.before to balance.after)
            }
        }

    @Test
    fun `a payment that another source only repeats is known already`() =
        runTest {
            withInMemoryLedger { database ->
                database.applyRequest(ImportRequest(listOf(file("Monzo", "Marcus", "-25")), TIME)).requireSaved()

                val report = database.previewRequest(ImportRequest(listOf(file("Marcus", "Monzo", "25")), TIME)).report

                assertEquals(emptyList(), report.transactionsMade)
                assertEquals(PaymentCounts(known = 1), report.sources.single().payments)
                assertEquals(0, report.paymentsInSeveral)
                assertEquals(emptyList(), report.newAccounts)
            }
        }

    @Test
    fun `rows that a rule left out and rows that are unread are said with why`() =
        runTest {
            withInMemoryLedger { database ->
                val first = file("Current", "Shop", "-10")
                val left = SourceRow(0, 2)
                val bad = SourceRow(0, 3)
                val withRows =
                    FileBatch(
                        first.fileName,
                        first.rows + (left to listOf("balance")) + (bad to listOf("broken")),
                        first.batch.copy(unread = listOf(Unread(bad, "Invalid amount"))),
                        first.original,
                        skipped = mapOf(left to "Balance rows"),
                    )

                val report = database.previewRequest(ImportRequest(listOf(withRows), TIME)).report

                assertEquals(listOf(Unread(left, "Balance rows")), report.sources.single().leftOut)
                assertEquals(listOf(Unread(bad, "Invalid amount")), report.sources.single().unread)
            }
        }
}
