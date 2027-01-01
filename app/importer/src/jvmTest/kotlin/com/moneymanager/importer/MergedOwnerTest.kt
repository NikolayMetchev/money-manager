package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MergedOwnerTest {
    /**
     * A bank's payment that a person says went to the current account, and the current account's receipt from another name
     * of its holder. Sources gave the two accounts different people, who were then found to be one.
     */
    @Test
    fun `an answered payment meets a receipt from an account of the merged holder`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement("Saver", "Saver" to null, "-200", "Holder" to null))
                database.import(statement("Current", "Current" to "Jo Bloggs", "200", "MR J BLOGGS" to "Joanna Bloggs"))
                database.mergeHolders()
                assertEquals(2, database.transactionCount())

                val claim =
                    database.read.ledgerQueries
                        .recordsForMatching(WORKED_OUT_SET_ASIDE, emptyList(), 0, emptyList())
                        .awaitAsList()
                        .single { it.standing == "CLAIMED" && it.account == "Holder" }
                val current = AnswerAccount.Known(database.entity("ACCOUNT", "current"))
                val answer = RequestDecision.CorrectAccount(claim.line_id, current)
                database.applyRequest(ImportRequest(time = TIME, decisions = listOf(answer))).requireSaved()

                assertEquals(1, database.transactionCount())
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.import(file: FileBatch) = applyRequest(ImportRequest(listOf(file), TIME)).requireSaved()

    private suspend fun LedgerDatabase.entity(
        kind: String,
        name: String,
    ) = testReads.entityReadsQueries.findEntityNames(kind, name).awaitAsOne()

    private suspend fun LedgerDatabase.mergeHolders() {
        val [other, holder] = listOf("joanna bloggs", "jo bloggs").map { entity("PERSON", it) }
        assertIs<MergeOutcome.Merged>(mergeEntity(other, holder, TIME))
    }

    private suspend fun LedgerDatabase.transactionCount() =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .size

    private fun statement(
        source: String,
        own: Pair<String, String?>,
        amount: String,
        other: Pair<String, String?>,
    ): FileBatch {
        val value = BigDecimal(amount)
        val record =
            ImportRecord(
                EventTime.DateOnly(LocalDate(2026, 12, 1)),
                "Payment",
                lines = listOf(line(Standing.Own, own, value), line(Standing.Claimed, other, -value)),
            )
        return FileBatch(
            "$source.csv",
            mapOf(SourceRow(0, 1) to listOf(source)),
            ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(source), records = listOf(record)),
            source.encodeToByteArray(),
        )
    }

    private fun line(
        standing: Standing,
        account: Pair<String, String?>,
        value: BigDecimal,
    ): ImportLine {
        val [name, owner] = account
        val owners = listOfNotNull(owner).map { Fact(PersonRecord(listOf(Fact(it)))) }
        return ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList(), owners = owners)),
            AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
            value,
            setOf(SourceRow(0, 1)),
            listOf(Place.Cell(0, 1, 0)),
        )
    }
}
