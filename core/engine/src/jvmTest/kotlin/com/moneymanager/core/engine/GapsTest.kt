package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.feeAccountsInForce
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.Gap
import com.moneymanager.core.model.GapKind
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class GapsTest {
    @Test
    fun `a withdrawal with the fee included waits on Unidentified until a person answers`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(withdrawal()), TIME)).requireSaved()
            val record = database.recordIn("Exchange")
            assertEquals(listOf(OpenGap(record, FEE, GapKind.PART)), database.openGaps())
            assertEquals(mapOf("Exchange" to "-100", UNIDENTIFIED to "100"), database.legsOf(record))

            val gbp = database.assetOf(record)
            val answer =
                RequestDecision.AnswerGap(
                    record,
                    FEE,
                    listOf(
                        AnswerLine(AnswerAccount.New("Exchange Fees"), gbp, BigDecimal("1")),
                        AnswerLine(AnswerAccount.Unknown, gbp, BigDecimal("99")),
                    ),
                )
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(answer))).requireSaved()
            assertEquals(emptyList(), database.openGaps())
            assertEquals(mapOf("Exchange" to "-100", "Exchange Fees" to "1", UNIDENTIFIED to "99"), database.legsOf(record))

            // The wallet's own record of what arrived can then be matched, and nothing is left on Unidentified.
            database.applyRequest(ImportRequest(listOf(walletDeposit()), TIME)).requireSaved()
            assertEquals(mapOf("Exchange" to "-100", "Exchange Fees" to "1", "Wallet" to "99"), database.legsOf(record))
        }

    @Test
    fun `saying nothing is missing closes the gap and leaves the rest on Unidentified`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(withdrawal()), TIME)).requireSaved()
            val record = database.recordIn("Exchange")
            val nothing = RequestDecision.NothingMissing(record, FEE)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(nothing))).requireSaved()
            assertEquals(emptyList(), database.openGaps())
            assertEquals(mapOf("Exchange" to "-100", UNIDENTIFIED to "100"), database.legsOf(record))
            assertEquals(
                listOf("The gap is answered already"),
                database.applyRequest(ImportRequest(time = TIME, decisions = listOf(nothing))).problems,
            )
        }

    @Test
    fun `another source of what arrived suggests the answer`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(withdrawal(), walletDeposit()), TIME)).requireSaved()
            val record = database.recordIn("Exchange")
            val suggestion = database.suggestedAnswers().single()
            assertEquals(database.recordIn("Wallet"), suggestion.from)
            assertEquals(listOf(BigDecimal("99"), BigDecimal("1")), suggestion.lines.map { it.amount })
            assertEquals(AnswerAccount.Fees(database.accountOf(record)), suggestion.lines.last().account)

            val take = RequestDecision.AnswerGap(record, FEE, suggestion.lines)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(take))).requireSaved()
            assertEquals(mapOf("Exchange" to "-100", "Exchange Fees" to "1", "Wallet" to "99"), database.legsOf(record))
            assertEquals(emptyList(), database.suggestedAnswers())
            val exchange = database.accountOf(record)
            assertEquals("Exchange Fees", database.entityDetails(database.feeAccountsInForce().getValue(exchange)).name)
        }

    @Test
    fun `an answer for another event is a transaction of its own and a statement takes it over`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(interestFee()), TIME)).requireSaved()
            val record = database.recordIn("Savings")
            assertEquals(listOf(OpenGap(record, INTEREST, GapKind.EVENT)), database.openGaps())

            val savings = database.accountOf(record)
            val gbp = database.assetOf(record)
            val answer =
                RequestDecision.AnswerGap(
                    record,
                    INTEREST,
                    listOf(
                        AnswerLine(AnswerAccount.Known(savings), gbp, BigDecimal("5")),
                        AnswerLine(AnswerAccount.New("Interest"), gbp, BigDecimal("-5")),
                    ),
                )
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(answer))).requireSaved()
            assertEquals(emptyList(), database.openGaps())
            assertEquals(2, database.transactionCount())
            assertEquals(BigDecimal("4.5"), database.savingsBalance())

            // The statement lists the interest: it is matched with the person's record and counted once.
            database.applyRequest(ImportRequest(listOf(interestStatement()), TIME)).requireSaved()
            assertEquals(2, database.transactionCount())
            assertEquals(BigDecimal("4.5"), database.savingsBalance())
        }

    @Test
    fun `a source that lists the account that day without the gap closes it`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(interestFee()), TIME)).requireSaved()
            assertEquals(1, database.openGaps().size)
            database.applyRequest(ImportRequest(listOf(savingsStatement()), TIME)).requireSaved()
            assertEquals(emptyList(), database.openGaps())
        }

    @Test
    fun `gaps are checked`() =
        ledger { database ->
            val blank = withdrawal(listOf(Gap(" ", GapKind.PART)))
            assertEquals(listOf("A gap needs a name"), database.applyRequest(ImportRequest(listOf(blank), TIME)).problems)
            val twice = withdrawal(listOf(Gap(FEE, GapKind.PART), Gap(FEE, GapKind.EVENT)))
            assertEquals(listOf("A record names a gap twice"), database.applyRequest(ImportRequest(listOf(twice), TIME)).problems)
            val event = withdrawal(listOf(Gap(FEE, GapKind.EVENT)))
            assertEquals(listOf("Invalid transfer lines"), database.applyRequest(ImportRequest(listOf(event), TIME)).problems)
        }

    private fun withdrawal(gaps: List<Gap> = listOf(Gap(FEE, GapKind.PART))) =
        statement("Exchange", DAY, listOf(Standing.Own to ("Exchange" to "-100")), gaps)

    private fun walletDeposit() =
        statement("Wallet", DAY, listOf(Standing.Own to ("Wallet" to "99"), Standing.Claimed to ("Exchange" to "-99")))

    private fun interestFee() =
        statement(
            "Savings",
            DAY,
            listOf(Standing.Own to ("Savings" to "-0.5"), Standing.Claimed to ("Interest fees" to "0.5")),
            listOf(Gap(INTEREST, GapKind.EVENT)),
        )

    private fun interestStatement() =
        statement("Savings statement", DAY, listOf(Standing.Own to ("Savings" to "5"), Standing.Claimed to ("Interest" to "-5")))

    private fun savingsStatement(): FileBatch {
        val before =
            statementRecord(LocalDate(2026, 11, 30), listOf(Standing.Own to ("Savings" to "10"), Standing.Claimed to ("Pay" to "-10")))
        val after =
            statementRecord(
                LocalDate(2026, 12, 2),
                listOf(Standing.Own to ("Savings" to "-3"), Standing.Claimed to ("Shop" to "3")),
                row = 2,
            )
        return batch("Savings statement", listOf(before, after))
    }

    private fun statement(
        source: String,
        date: LocalDate,
        lines: List<Pair<Standing, Pair<String, String>>>,
        gaps: List<Gap> = emptyList(),
    ) = batch(source, listOf(statementRecord(date, lines, gaps)))

    private fun statementRecord(
        date: LocalDate,
        lines: List<Pair<Standing, Pair<String, String>>>,
        gaps: List<Gap> = emptyList(),
        row: Int = 1,
    ) = ImportRecord(
        EventTime.DateOnly(date),
        "Movement",
        lines =
            lines.map { [standing, line] ->
                val [account, amount] = line
                ImportLine(
                    standing,
                    LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
                    GBP,
                    BigDecimal(amount),
                    setOf(SourceRow(0, row)),
                    listOf(Place.Cell(0, row, 0)),
                )
            },
        gaps = gaps,
    )

    private fun batch(
        source: String,
        records: List<ImportRecord>,
    ) = FileBatch(
        "$source.csv",
        records.indices.associate { SourceRow(0, it + 1) to listOf(source) },
        ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(source), records = records),
        source.encodeToByteArray(),
    )

    private fun ledger(test: suspend (MoneyManagerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun MoneyManagerDatabase.recordIn(file: String): Long =
        reportQueries
            .reportRecords()
            .awaitAsList()
            .first { record ->
                reportQueries
                    .reportSources()
                    .awaitAsList()
                    .single { it.source_id == record.source_id }
                    .name == "$file.csv"
            }.id

    private suspend fun MoneyManagerDatabase.legsOf(record: Long): Map<String, String> {
        val transaction = ledgerQueries.recordTransaction(record).awaitAsOne()
        return ledgerQueries
            .transactionLegsWithAccounts(transaction)
            .awaitAsList()
            .groupBy({ it.account }, { BigDecimal(it.amount) })
            .mapValues { [_, amounts] -> amounts.fold(BigDecimal.ZERO) { sum, amount -> sum + amount }.plain() }
    }

    private suspend fun MoneyManagerDatabase.legOf(record: Long) =
        ledgerQueries
            .transactionLegsWithAccounts(ledgerQueries.recordTransaction(record).awaitAsOne())
            .awaitAsList()
            .first { it.account_id != null && it.amount.startsWith("-") }

    private suspend fun MoneyManagerDatabase.accountOf(record: Long): Long = checkNotNull(legOf(record).account_id)

    private suspend fun MoneyManagerDatabase.assetOf(record: Long): Long = checkNotNull(legOf(record).asset_id)

    private suspend fun MoneyManagerDatabase.savingsBalance(): BigDecimal =
        ledgerQueries
            .allLegs()
            .awaitAsList()
            .filter { it.account == "Savings" }
            .fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) }

    private suspend fun MoneyManagerDatabase.transactionCount(): Int =
        ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .size

    private companion object {
        const val FEE = "Withdrawal fee"
        const val INTEREST = "Interest earned"
        val DAY = LocalDate(2026, 12, 1)
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
    }
}
