package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant
import com.moneymanager.presenter.parts.Standing as Verdict

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun line(
    account: String,
    amount: String,
    currency: String = "GBP",
    standing: Standing = Standing.Claimed,
) = ImportLine(
    standing,
    LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
    AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(currency)))),
    BigDecimal(amount),
    setOf(SourceRow(0, 1)),
    listOf(Place.Cell(0, 1, 0)),
)

private fun paid(
    date: String,
    account: String,
    amount: String,
    currency: String = "GBP",
) = listOf(
    line(account, amount, currency, Standing.Own),
    line("Shop", (BigDecimal.ZERO - BigDecimal(amount)).toString(), currency),
).let { date to it }

/** What a statement says [account] holds at the end of January. */
private fun says(
    account: String,
    held: String,
    currency: String = "GBP",
) = "2026-01-31" to listOf(line(account, held, currency, Standing.Stated(StatedFigure.Balance())))

private fun file(vararg records: Pair<String, List<ImportLine>>): FileBatch {
    val rowed =
        records.mapIndexed { index, [date, lines] ->
            val row = SourceRow(0, index + 1)
            ImportRecord(
                EventTime.DateOnly(LocalDate.parse(date)),
                "Row ${row.row}",
                lines = lines.map { it.copy(rows = setOf(row), places = listOf(Place.Cell(0, row.row, 0))) },
            )
        }
    val batch = ImportBatch(SourceKey("bank"), producedAt = NOW, reading = Reading("bank"), records = rowed)
    return FileBatch("bank.csv", rowed.indices.associate { SourceRow(0, it + 1) to listOf("bank") }, batch, "bank".encodeToByteArray())
}

class UnreconciledTest {
    @Test
    fun `a first difference that nothing accounts for is said wherever the account is shown`() =
        runTest {
            withTestLedger { ledger ->
                val records =
                    file(
                        paid("2026-01-01", "Both", "10"),
                        paid("2026-01-02", "Both", "-10"),
                        paid("2026-01-03", "Both", "10", "EUR"),
                        says("Both", "5"),
                        says("Both", "4", "EUR"),
                        paid("2026-01-01", "One", "10"),
                        says("One", "4"),
                        says("Bare", "7"),
                    )
                ledger.database.applyRequest(ImportRequest(listOf(records), NOW.onTestDevice())).requireSaved()
                val pages = AccountsPages(ledger, { LocalDate(2026, 12, 20) }, { NOW.onTestDevice() })
                val list = pages.list(emptySet())
                val items = (list.groups.flatMap { it.accounts } + list.empty + list.unused + list.others).associateBy { it.name }

                assertEquals("2 of 2 unreconciled", assertNotNull(items["Both"]).says)
                assertEquals(Verdict.UNEXPLAINED, items.getValue("Both").standing)
                assertEquals("6 GBP unreconciled", assertNotNull(items["One"]).says.replace(".00", ""))
                assertEquals("7 GBP unreconciled", assertNotNull(items["Bare"]).says.replace(".00", ""))

                val both = assertNotNull(pages.named("Both"))
                val page = assertNotNull(pages.account(both))
                val holdings = page.holdings.listed + page.holdings.more + page.holdings.gone
                assertEquals(listOf(Verdict.UNEXPLAINED), holdings.map { it.standing })
                val statements = pages.payments(both, PaymentFilter()).lines.filterIsInstance<StatementSays>()
                assertEquals(listOf(Verdict.UNEXPLAINED, Verdict.UNEXPLAINED), statements.map { it.standing })

                // A person says whose it is, which makes an account without payments one of ours.
                val bareId = assertNotNull(pages.named("Bare"))
                assertEquals(SaveOutcome.Saved(), pages.addFact(bareId, TypedFact.NewOwner("Robin Ash")))
                val bare = assertNotNull(pages.account(bareId))
                assertEquals(
                    "7 GBP unreconciled with the statement of 31 January 2026",
                    bare.verdict
                        .single { "unreconciled" in it.says }
                        .says
                        .replace(".00", ""),
                )
            }
        }
}
