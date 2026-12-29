package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.database.writer.write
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
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.test.database.insertTestChange
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class EngineVersionTest {
    @Test
    fun `a new database is ready and its first change records the rules`() =
        ledger { database ->
            assertEquals(RulesOpening.Ready, database.openForWriting(APP, TIME))
            database.applyRequest(ImportRequest(listOf(bank()), TIME)).requireSaved()
            assertEquals(
                MATCHING_RULES.toLong(),
                database.read.decisionsQueries
                    .latestRules()
                    .awaitAsOne(),
            )
            assertEquals(RulesOpening.Ready, database.openForWriting(APP, TIME))
        }

    @Test
    fun `if nothing comes out differently nobody is asked`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), card()), TIME)).requireSaved()
            database.stampOlderRules()
            assertEquals(RulesOpening.Ready, database.openForWriting(APP, TIME))
            assertEquals(
                MATCHING_RULES.toLong(),
                database.read.decisionsQueries
                    .latestRules()
                    .awaitAsOne(),
            )
            database.applyRequest(ImportRequest(listOf(savings()), TIME)).requireSaved()
        }

    @Test
    fun `newer rules recognise accounts again`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank()), TIME)).requireSaved()
            val before = database.lineAccounts()
            // What older rules made of it: a line that no account was recognised for.
            database.write.entitiesQueries.clearLineAccount(before.keys.first())
            database.stampOlderRules()
            database.openForWriting(APP, TIME)
            assertEquals(before, database.lineAccounts())
        }

    @Test
    fun `newer rules show their report first and the database is only read until it is accepted`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), card()), TIME)).requireSaved()
            val [transaction] = database.transactionIds()
            // What older rules worked out: the two records were never put together.
            database.write.ledgerQueries.deleteTransaction(transaction)
            database.stampOlderRules()

            val opening = assertIs<RulesOpening.Improved>(database.openForWriting(APP, TIME))
            assertEquals(RequestStatus.READY, opening.report.status)
            assertEquals(1, opening.report.transactionsMade.size)
            assertEquals(emptyList(), database.transactionIds())
            assertEquals(
                listOf("Money Manager works some transactions out differently now. Accept its report first"),
                database.applyRequest(ImportRequest(listOf(savings()), TIME)).problems,
            )

            assertEquals(RequestStatus.SAVED, opening.accept().status)
            val change =
                database.read.ledgerQueries
                    .changes()
                    .awaitAsList()
                    .last()
            assertEquals(APP, database.workedOutAgainBy(change))
            assertEquals(1, database.transactionIds().size)
            database.applyRequest(ImportRequest(listOf(savings()), TIME)).requireSaved()
            assertEquals(RulesOpening.Ready, database.openForWriting(APP, TIME))
        }

    @Test
    fun `a report accepted after something else was saved saves nothing`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), card()), TIME)).requireSaved()
            database.write.ledgerQueries.deleteTransaction(database.transactionIds().single())
            database.stampOlderRules()
            val first = assertIs<RulesOpening.Improved>(database.openForWriting(APP, TIME))
            assertIs<RulesOpening.Improved>(database.openForWriting(APP, TIME)).accept().requireSaved()
            assertEquals(RequestStatus.STALE, first.accept().status)
        }

    @Test
    fun `never backwards`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank()), TIME)).requireSaved()
            assertEquals(RulesOpening.Ready, database.openForWriting("9.0.0", TIME, rules = MATCHING_RULES + 1))
            assertEquals(RulesOpening.TooOld(MATCHING_RULES + 1), database.openForWriting(APP, TIME))
            assertEquals(
                listOf("A newer version of Money Manager changed this database. Update the app to change it"),
                database.applyRequest(ImportRequest(listOf(card()), TIME)).problems,
            )
        }

    @Test
    fun `decisions still hold`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), card()), TIME)).requireSaved()
            val record =
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .first()
                    .record_id
            val void = RequestDecision.Void(record, "Never happened")
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(void))).requireSaved()
            database.write.ledgerQueries.deleteTransaction(database.transactionIds().single())
            database.stampOlderRules()
            assertIs<RulesOpening.Improved>(database.openForWriting(APP, TIME)).accept().requireSaved()
            assertEquals(
                listOf("Never happened"),
                database.transactionIds().map {
                    database.read.ledgerQueries
                        .transaction(it)
                        .awaitAsOne()
                        .void_reason
                },
            )
        }

    // As an app with the rules before these left the database.
    private suspend fun LedgerDatabase.stampOlderRules() {
        write.decisionsQueries.saveChangeRules(insertTestChange(TIME.time.toString()), (MATCHING_RULES - 1).toLong())
    }

    private suspend fun LedgerDatabase.lineAccounts(): Map<Long, Long> =
        read.ledgerQueries
            .matchingLineAccounts()
            .awaitAsList()
            .associate { it.record_line_id to it.account_id }

    private suspend fun LedgerDatabase.transactionIds(): List<Long> =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()

    private fun bank() = file("Bank", Standing.Own to "Current", Standing.Claimed to "Card")

    private fun card() = file("Card", Standing.Claimed to "Current", Standing.Own to "Card")

    private fun savings() = file("Savings", Standing.Own to "Savings", Standing.Claimed to "Pay", day = 2)

    private fun file(
        source: String,
        from: Pair<Standing, String>,
        to: Pair<Standing, String>,
        day: Int = 1,
    ) = FileBatch(
        "$source.csv",
        mapOf(SourceRow(0, 1) to listOf(source)),
        ImportBatch(
            SourceKey(source),
            producedAt = TIME.time,
            reading = Reading(source),
            records =
                listOf(
                    ImportRecord(
                        EventTime.DateOnly(LocalDate(2026, 12, day)),
                        "Card payment",
                        lines = listOf(line(from, "-50"), line(to, "50")),
                    ),
                ),
        ),
        source.encodeToByteArray(),
    )

    private fun line(
        side: Pair<Standing, String>,
        amount: String,
    ) = ImportLine(
        side.first,
        LineAccount.Reported(AccountRecord(listOf(Fact(side.second)), emptyList())),
        GBP,
        BigDecimal(amount),
        setOf(SourceRow(0, 1)),
        listOf(Place.Cell(0, 1, 0)),
    )

    private fun ledger(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private companion object {
        const val APP = "2.3.0"
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
    }
}
