package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.feeAccountsInForce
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
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FeeAccountsTest {
    @Test
    fun `the first fee opens the fee account and later ones use it again`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            val exchange = database.accountNamed("exchange")
            val fees = database.feeAccountsInForce().getValue(exchange)
            assertEquals("Exchange Fees", database.nameOf(fees))
            assertEquals(listOf("ADDED FEE_ACCOUNT $fees"), database.feeAccountHistory(exchange))
            database.import(statement("Two", purchase("Exchange", day = 2)))
            assertEquals(mapOf(exchange to fees), database.feeAccountsInForce())
            assertEquals(mapOf(fees to "2"), database.feeLegs())
            val other = database.createEntity(EntityKind.ACCOUNT, "Other", TIME)
            assertFails { database.write.entitiesQueries.insertFeeAccountLink(exchange, other) }
        }

    @Test
    fun `importing twice changes nothing`() =
        fees { database ->
            val file = statement("One", purchase("Exchange"))
            database.import(file)
            val exchange = database.accountNamed("exchange")
            val opened = database.feeAccountsInForce().getValue(exchange)
            assertFalse(database.applyRequest(ImportRequest(listOf(file), TIME)).requireSaved().changed)
            // The same rows read by another strategy are worked out again, and come out the same.
            val again = statement("One", purchase("Exchange"), readBy = "Newer")
            database.applyRequest(ImportRequest(listOf(again), TIME)).requireSaved()
            assertEquals(mapOf(exchange to opened), database.feeAccountsInForce())
            assertEquals(mapOf(opened to "1"), database.feeLegs())
            assertEquals(1, database.feeAccountHistory(exchange).size)
            assertEquals(listOf("ADDED Exchange Fees"), database.shownNames(opened))
        }

    @Test
    fun `the fee account follows a rename of its account`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            val exchange = database.accountNamed("exchange")
            val opened = database.feeAccountsInForce().getValue(exchange)
            database.renameEntity(exchange, "Coin Exchange", TIME)
            database.import(statement("Two", purchase("Exchange", day = 2)))
            assertEquals(mapOf(exchange to opened), database.feeAccountsInForce())
            assertEquals("Coin Exchange Fees", database.nameOf(opened))
            assertEquals(mapOf(opened to "2"), database.feeLegs())
            assertEquals(
                listOf("ADDED Exchange Fees", "REMOVED Exchange Fees", "ADDED Coin Exchange Fees"),
                database.shownNames(opened),
            )
        }

    @Test
    fun `a fee account that a person renamed is still used and keeps that name`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            val exchange = database.accountNamed("exchange")
            val opened = database.feeAccountsInForce().getValue(exchange)
            database.renameEntity(opened, "Trading costs", TIME)
            database.renameEntity(exchange, "Coin Exchange", TIME)
            database.import(statement("Two", purchase("Exchange", day = 2)))
            assertEquals("Trading costs", database.nameOf(opened))
            assertEquals(setOf("Exchange Fees", "Trading costs"), database.entityDetails(opened).names.toSet())
            assertEquals(mapOf(opened to "2"), database.feeLegs())
        }

    @Test
    fun `an account that is only called like a fee account is another one`() =
        fees { database ->
            database.import(statement("One", payment("Exchange", "Exchange Fees")))
            val namesake = database.accountNamed("exchange fees")
            database.import(statement("Two", purchase("Exchange", day = 2)))
            val opened = database.feeAccountsInForce().getValue(database.accountNamed("exchange"))
            assertNotEquals(namesake, opened)
            assertEquals(mapOf(opened to "1"), database.feeLegs())
        }

    @Test
    fun `each account has its own fee account`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            database.import(statement("Two", purchase("Broker", day = 2)))
            assertEquals(
                2,
                database
                    .feeAccountsInForce()
                    .values
                    .toSet()
                    .size,
            )
            assertEquals(
                setOf("Exchange Fees", "Broker Fees"),
                database
                    .feeLegs()
                    .keys
                    .map { database.nameOf(it) }
                    .toSet(),
            )
        }

    @Test
    fun `a fee that nobody states opens the fee account of the sender`() =
        fees { database ->
            database.import(statement("One", transfer("Exchange", "Wallet", "-100")))
            assertTrue(database.feeAccountsInForce().isEmpty())
            database.import(statement("Two", transfer("Wallet", "Exchange", "99")))
            val opened = database.feeAccountsInForce().getValue(database.accountNamed("exchange"))
            assertEquals(mapOf(opened to "1"), database.feeLegs())
        }

    @Test
    fun `after a merge fees go to the fee account of the one that stays and undoing it puts both back`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            database.import(statement("Two", purchase("Broker", day = 2)))
            val [exchange, broker] = listOf("exchange", "broker").map { database.accountNamed(it) }
            val before = database.feeAccountsInForce()
            val merge = assertIs<MergeOutcome.Merged>(database.mergeEntity(broker, exchange, TIME))
            assertEquals(mapOf(exchange to before.getValue(exchange)), database.feeAccountsInForce())
            assertEquals(mapOf(before.getValue(exchange) to "2"), database.feeLegs())
            assertTrue(database.entities(EntityKind.ACCOUNT).none { it.id == before.getValue(broker) })
            database.withdrawDecision(merge.decision, TIME)
            assertEquals(before, database.feeAccountsInForce())
            assertEquals(before.values.associateWith { "1" }, database.feeLegs())
            assertEquals("Broker Fees", database.nameOf(before.getValue(broker)))
            assertEquals(1, database.feeAccountHistory(broker).size)
        }

    @Test
    fun `a merge that leaves no fee on either fee account keeps both`() =
        fees { database ->
            // After the merge, two statements of one account say the same, with another payee.
            database.import(statement("One", purchase("Exchange")))
            database.import(statement("Two", purchase("Broker", shop = "Market")))
            val [exchange, broker] = listOf("exchange", "broker").map { database.accountNamed(it) }
            val before = database.feeAccountsInForce()
            val merge = assertIs<MergeOutcome.Merged>(database.mergeEntity(broker, exchange, TIME))
            assertEquals(mapOf(exchange to before.getValue(exchange)), database.feeAccountsInForce())
            assertEquals("Exchange Fees", database.nameOf(before.getValue(exchange)))
            database.withdrawDecision(merge.decision, TIME)
            assertEquals(before, database.feeAccountsInForce())
            assertEquals(before.values.associateWith { "1" }, database.feeLegs())
        }

    @Test
    fun `an account without a fee account uses that of the one merged into it until the merge is undone`() =
        fees { database ->
            database.import(statement("One", payment("Exchange", "Shop")))
            database.import(statement("Two", purchase("Broker", day = 2)))
            val [exchange, broker] = listOf("exchange", "broker").map { database.accountNamed(it) }
            val fees = database.feeAccountsInForce().getValue(broker)
            val merge = assertIs<MergeOutcome.Merged>(database.mergeEntity(broker, exchange, TIME))
            database.import(statement("Three", purchase("Exchange", day = 3)))
            assertEquals(mapOf(exchange to fees), database.feeAccountsInForce())
            assertEquals("Exchange Fees", database.nameOf(fees))
            assertEquals(mapOf(fees to "2"), database.feeLegs())
            database.withdrawDecision(merge.decision, TIME)
            val after = database.feeAccountsInForce()
            assertEquals(fees, after.getValue(broker))
            assertEquals("Broker Fees", database.nameOf(fees))
            assertEquals("Exchange Fees", database.nameOf(after.getValue(exchange)))
            assertEquals(after.values.associateWith { "1" }, database.feeLegs())
        }

    @Test
    fun `a fee account merged into another account is followed there`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            database.import(statement("Two", purchase("Broker", day = 2)))
            val [exchange, broker] = listOf("exchange", "broker").map { database.accountNamed(it) }
            val before = database.feeAccountsInForce()
            val kept = before.getValue(exchange)
            val merge = assertIs<MergeOutcome.Merged>(database.mergeEntity(before.getValue(broker), kept, TIME))
            database.import(statement("Three", purchase("Broker", day = 3)))
            assertEquals(mapOf(exchange to kept, broker to kept), database.feeAccountsInForce())
            assertEquals(mapOf(kept to "3"), database.feeLegs())
            val charges = database.createEntity(EntityKind.ACCOUNT, "Charges", TIME)
            val second = assertIs<MergeOutcome.Merged>(database.mergeEntity(kept, charges, TIME))
            assertEquals(mapOf(charges to "3"), database.feeLegs())
            database.withdrawDecision(second.decision, TIME)
            assertEquals(mapOf(kept to "3"), database.feeLegs())
            database.withdrawDecision(merge.decision, TIME)
            assertEquals(before, database.feeAccountsInForce())
        }

    @Test
    fun `a database from before fee accounts were kept gets them when it is opened`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            val exchange = database.accountNamed("exchange")
            val change = database.insertTestChange(TIME.time.toString())
            database.removeFeeAccountLinks(exchange, change)
            database.write.decisionsQueries.saveChangeRules(change, MATCHING_RULES - 1L)
            assertTrue(database.feeAccountsInForce().isEmpty())
            assertEquals(RulesOpening.Ready, database.openForWriting("2.0.0", TIME))
            assertEquals(mapOf(database.feeAccountsInForce().getValue(exchange) to "1"), database.feeLegs())
        }

    @Test
    fun `erasing the only file with a fee leaves no fee account`() =
        fees { database ->
            database.import(statement("One", payment("Exchange", "Shop")))
            val accounts = database.accountNames()
            database.import(statement("Two", purchase("Exchange", day = 2)))
            val exchange = database.accountNamed("exchange")
            assertTrue(database.changeFileSource(SourceKey("Two"), SourceChange.ERASE, TIME))
            assertTrue(database.feeAccountsInForce().isEmpty())
            assertEquals(accounts, database.accountNames())
            assertEquals(listOf("ADDED", "REMOVED"), database.feeAccountHistory(exchange).map { it.substringBefore(' ') })
        }

    @Test
    fun `the files give the same accounts in any order`() {
        val files =
            listOf(
                statement("One", purchase("Exchange")),
                statement("Two", payment("Broker", "Exchange Fees", day = 2)),
                statement("Three", purchase("Broker", day = 3)),
            )
        val outcomes =
            listOf(files, files.reversed()).map { order ->
                var outcome = emptyList<String>()
                fees { database ->
                    for (file in order) database.import(file)
                    outcome = database.accountNames() + database.feeAccountsInForce().map { database.nameOf(it.value) }.sorted()
                }
                outcome
            }
        assertEquals(outcomes.first(), outcomes.last())
    }

    @Test
    fun `a fee account that fees use is not deleted and one that a person kept without fees is`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            val exchange = database.accountNamed("exchange")
            val opened = database.feeAccountsInForce().getValue(exchange)
            assertFailsWith<IllegalArgumentException> { database.deleteEntity(opened, TIME) }
            database.renameEntity(opened, "Trading costs", TIME)
            database.renameEntity(exchange, "Coin Exchange", TIME)
            assertTrue(database.changeFileSource(SourceKey("One"), SourceChange.ERASE, TIME))
            assertEquals(mapOf(exchange to opened), database.feeAccountsInForce())
            database.deleteEntity(opened, TIME)
            assertTrue(database.feeAccountsInForce().isEmpty())
        }

    @Test
    fun `a transaction with a fee that two sources state is explained`() =
        fees { database ->
            database.import(statement("One", purchase("Exchange")))
            database.import(statement("Two", purchase("Exchange"), readBy = "One"))
            val transaction =
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .map { it.transaction_id }
                    .distinct()
                    .single()
            assertEquals(1, database.explainTransaction(transaction)!!.joins.size)
        }

    private fun fees(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.import(file: FileBatch) =
        assertTrue(applyRequest(ImportRequest(listOf(file), TIME)).requireSaved().changed)

    private suspend fun LedgerDatabase.accountNamed(key: String): Long =
        testReads.entityReadsQueries.findEntityNames("ACCOUNT", key).awaitAsOne()

    private suspend fun LedgerDatabase.nameOf(account: Long): String = read.entitiesQueries.entityName(account).awaitAsOne()

    private suspend fun LedgerDatabase.accountNames(): List<String> =
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .map { it.name }
            .sorted()

    private suspend fun LedgerDatabase.feeAccountHistory(account: Long): List<String> =
        testReads.entityReadsQueries
            .historyForEntity(account)
            .awaitAsList()
            .filter { it.fact == "FEE_ACCOUNT" }
            .map { "${it.action} ${it.fact} ${it.value_}" }

    private suspend fun LedgerDatabase.shownNames(account: Long): List<String> =
        testReads.entityReadsQueries
            .historyForEntity(account)
            .awaitAsList()
            .filter { it.fact == "SHOWN_NAME" }
            .map { "${it.action} ${it.value_}" }

    /** What each fee account holds. */
    private suspend fun LedgerDatabase.feeLegs(): Map<Long, String> {
        val fees = feeAccountsInForce().values.toSet()
        return read.integrityChecksQueries
            .allLegsForIntegrity()
            .awaitAsList()
            .filter { it.account_id in fees }
            .groupBy({ checkNotNull(it.account_id) }, { BigDecimal(it.amount) })
            .mapValues { [_, amounts] -> amounts.fold(BigDecimal.ZERO, BigDecimal::plus).toString() }
    }

    private fun statement(
        source: String,
        record: ImportRecord,
        readBy: String = source,
    ): FileBatch =
        FileBatch(
            "$source.csv",
            record.lines
                .flatMap { it.rows }
                .distinct()
                .associateWith { listOf("row") },
            ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(readBy), records = listOf(record)),
            source.encodeToByteArray(),
        )

    /** Something bought for 10, with a fee of 1 on top. */
    private fun purchase(
        account: String,
        day: Int = 1,
        shop: String = "Shop",
    ) = record(
        day,
        line(Standing.Own, reported(account), "-11"),
        line(Standing.Claimed, reported(shop), "10"),
        line(Standing.Claimed, LineAccount.FeeOf(0), "1"),
    )

    private fun payment(
        account: String,
        payee: String,
        day: Int = 1,
    ) = record(day, line(Standing.Own, reported(account), "-5"), line(Standing.Claimed, reported(payee), "5"))

    /** One side of a transfer that both statements give the same identifier. */
    private fun transfer(
        account: String,
        other: String,
        amount: String,
    ) = record(
        1,
        line(Standing.Own, reported(account), amount),
        line(Standing.Claimed, reported(other), if (amount.startsWith("-")) amount.drop(1) else "-$amount"),
    ).copy(identifiers = setOf(TransactionIdentifier("Transfer", "T1")))

    private fun record(
        day: Int,
        vararg lines: ImportLine,
    ) = ImportRecord(EventTime.DateOnly(LocalDate(2026, 12, day)), "Payment", lines = lines.toList())

    private fun reported(name: String) = LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList()))

    private fun line(
        standing: Standing,
        account: LineAccount,
        amount: String,
    ) = ImportLine(
        standing,
        account,
        AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
        BigDecimal(amount),
        setOf(SourceRow(0, 1)),
        listOf(Place.Cell(0, 1, 0)),
    )
}
