package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AccountIdentifier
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
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.SameAccountReason
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class EntityEditsTest {
    @Test
    fun `a created account is renamed and keeps its old name for the next file`() =
        edits { database ->
            val account = database.createEntity(EntityKind.ACCOUNT, "Holiday fund", TIME)
            assertTrue(database.renameEntity(account, "Holidays", TIME))
            val details = database.entityDetails(account)
            assertEquals("Holidays", details.name)
            assertEquals(setOf("Holiday fund", "Holidays"), details.names.toSet())
            database.import(statement("Bank", payment("Holiday fund", "Hotel", "-40")))
            assertEquals(account, database.accountNamed("holiday fund"))
            assertEquals(
                "Holidays",
                database.read.entitiesQueries
                    .entityName(account)
                    .awaitAsOne(),
            )
            assertEquals(
                listOf("ADDED Holiday fund", "REMOVED Holiday fund", "ADDED Holidays"),
                database.shownNames(account),
            )
        }

    @Test
    fun `adding an owner keeps the spelling of the shown name`() =
        edits { database ->
            database.import(statement("Old", payment("COINBASE", "Shop", "-10")))
            database.import(statement("New", payment("Coinbase", "Cafe", "-5"), producedAt = TIME.time + 1.minutes))
            val account = database.accountNamed("coinbase")
            assertEquals("Coinbase", database.entityDetails(account).name)
            val person = database.createEntity(EntityKind.PERSON, "Jo", TIME)
            database.addEntityFacts(account, listOf(TypedFact.Owner(person)), TIME)
            assertEquals("Coinbase", database.entityDetails(account).name)
            assertEquals(listOf("ADDED COINBASE", "REMOVED COINBASE", "ADDED Coinbase"), database.shownNames(account))
        }

    @Test
    fun `a rename that only changes capitals takes effect both ways`() =
        edits { database ->
            database.import(statement("Bank", payment("COINBASE", "Shop", "-10")))
            val account = database.accountNamed("coinbase")
            listOf("Coinbase", "COINBASE", "Coinbase").forEachIndexed { index, name ->
                val at = TIME.copy(time = TIME.time + (index + 1).minutes)
                assertTrue(database.renameEntity(account, name, at))
                assertEquals(name, database.entityDetails(account).name)
            }
        }

    @Test
    fun `a name a source gives is refused and saying it again withdraws the refusal`() =
        edits { database ->
            database.import(statement("Bank", payment("Current", "Shop", "-10")))
            val current = database.accountNamed("current")
            database.addEntityFacts(current, listOf(TypedFact.Name("Main account")), TIME)
            database.removeEntityFact(current, TypedFact.Name("Current"), TIME)
            assertEquals(listOf("Main account"), database.entityDetails(current).names)
            database.removeEntityFact(current, TypedFact.Name("Main account"), TIME)
            assertTrue(database.entityDetails(current).names.isEmpty())
            database.addEntityFacts(current, listOf(TypedFact.Name("Current")), TIME)
            assertEquals(listOf("Current"), database.entityDetails(current).names)
            val facts =
                database.testReads.entityReadsQueries
                    .historyForEntity(current)
                    .awaitAsList()
                    .map { "${it.action} ${it.fact} ${it.value_}" }
            assertTrue("ADDED NOT_NAME current" in facts && "REMOVED NOT_NAME current" in facts, facts.toString())
        }

    @Test
    fun `an edited account stays when its file is removed and is found again when it comes back`() =
        edits { database ->
            database.import(statement("Bank", payment("Current", "Shop", "-10")))
            val current = database.accountNamed("current")
            database.addEntityFacts(current, listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour("7721"))), TIME)
            assertTrue(database.changeFileSource(SourceKey("Bank"), SourceChange.REMOVE, TIME))
            assertEquals(
                "Current",
                database.read.entitiesQueries
                    .entityName(current)
                    .awaitAsOne(),
            )
            assertEquals(listOf("Card last four" to "7721"), database.entityDetails(current).identifiers)
            assertNull(
                database.testReads.entityReadsQueries
                    .findEntityNames("ACCOUNT", "shop")
                    .awaitAsOneOrNull(),
            )
            assertTrue(database.changeFileSource(SourceKey("Bank"), SourceChange.RESTORE, TIME))
            assertEquals(current, database.accountNamed("current"))
        }

    @Test
    fun `a merge moves the legs and undoing it puts everything back`() =
        edits { database ->
            database.import(statement("Bank", payment("Current", "Shop", "-10")))
            database.import(statement("Card", payment("Main account", "Cafe", "-5")))
            val current = database.accountNamed("current")
            val main = database.accountNamed("main account")
            val merge = assertIs<MergeOutcome.Merged>(database.mergeEntity(main, current, TIME))
            assertEquals(setOf("Current" to "-10", "Current" to "-5", "Shop" to "10", "Cafe" to "5"), database.legs())
            val listed = database.entities(EntityKind.ACCOUNT).single { it.id == current }
            assertEquals(setOf("Current", "Main account"), listed.names.toSet())
            assertEquals(listOf(main), listed.merged)
            assertTrue(database.entities(EntityKind.ACCOUNT).none { it.id == main })
            assertEquals(current, database.entityDetails(main).id)
            database.withdrawDecision(merge.decision, TIME)
            assertEquals(setOf("Current" to "-10", "Main account" to "-5", "Shop" to "10", "Cafe" to "5"), database.legs())
            assertEquals("Main account", database.entityDetails(main).name)
            val history =
                database.testReads.entityReadsQueries
                    .historyForEntity(main)
                    .awaitAsList()
                    .filter { it.fact == "MERGED_INTO" }
            assertEquals(listOf("ADDED", "REMOVED"), history.map { it.action })
        }

    @Test
    fun `two accounts that met in one transaction are not merged`() =
        edits { database ->
            database.import(statement("Bank", payment("Current", "Savings", "-10")))
            val current = database.accountNamed("current")
            val savings = database.accountNamed("savings")
            val refused = assertIs<MergeOutcome.Refused>(database.mergeEntity(savings, current, TIME))
            assertEquals(database.transactions(), refused.transactions)
            assertTrue(
                database.testReads.decisionReadsQueries
                    .activeDecisions()
                    .awaitAsList()
                    .isEmpty(),
            )
        }

    @Test
    fun `merges follow one another and undoing the second leaves the first`() =
        edits { database ->
            database.import(statement("A", payment("Alpha", "Shop", "-1")))
            database.import(statement("B", payment("Beta", "Shop", "-2")))
            database.import(statement("C", payment("Gamma", "Shop", "-3")))
            val [alpha, beta, gamma] = listOf("alpha", "beta", "gamma").map { database.accountNamed(it) }
            assertIs<MergeOutcome.Merged>(database.mergeEntity(alpha, beta, TIME))
            val second = assertIs<MergeOutcome.Merged>(database.mergeEntity(beta, gamma, TIME))
            assertEquals(gamma, database.entityDetails(alpha).id)
            assertEquals(
                setOf("Gamma"),
                database
                    .legs()
                    .map { it.first }
                    .filter { it != "Shop" }
                    .toSet(),
            )
            assertFailsWith<IllegalArgumentException> { database.mergeEntity(gamma, alpha, TIME) }
            database.withdrawDecision(second.decision, TIME)
            assertEquals(beta, database.entityDetails(alpha).id)
            assertEquals(
                setOf("Beta", "Gamma"),
                database
                    .legs()
                    .map { it.first }
                    .filter { it != "Shop" }
                    .toSet(),
            )
        }

    @Test
    fun `accounts of a merged person are owned by the one who stays`() =
        edits { database ->
            val account = database.createEntity(EntityKind.ACCOUNT, "Joint", TIME)
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", TIME)
            val joanna = database.createEntity(EntityKind.PERSON, "Joanna Bloggs", TIME)
            database.addEntityFacts(account, listOf(TypedFact.Owner(joanna)), TIME)
            assertEquals(listOf(joanna), database.entityDetails(account).owners)
            assertIs<MergeOutcome.Merged>(database.mergeEntity(joanna, jo, TIME))
            assertEquals(listOf(jo), database.entityDetails(account).owners)
            database.removeEntityFact(account, TypedFact.Owner(joanna), TIME)
            assertTrue(database.entityDetails(account).owners.isEmpty())
        }

    @Test
    fun `only an account that nothing else describes or needs is deleted`() =
        edits { database ->
            val spare = database.createEntity(EntityKind.ACCOUNT, "Spare", TIME)
            database.setEntityPattern(spare, "SPARE .*", TIME)
            database.import(statement("Bank", payment("Current", "Shop", "-10")))
            val current = database.accountNamed("current")
            assertFailsWith<IllegalArgumentException> { database.deleteEntity(current, TIME) }
            database.deleteEntity(spare, TIME)
            assertNull(
                database.testReads.entityReadsQueries
                    .findEntityNames("ACCOUNT", "spare")
                    .awaitAsOneOrNull(),
            )
            val history =
                database.testReads.entityReadsQueries
                    .historyForEntity(spare)
                    .awaitAsList()
                    .map { "${it.action} ${it.fact}" }
            assertEquals("REMOVED SHOWN_NAME", history.last())
            assertTrue("REMOVED PATTERN" in history)
        }

    @Test
    fun `replaying names identifiers and owners gives what an account has after every way of changing it`() =
        edits { database ->
            val file = statement("Bank", payment("Current", "Shop", "-10"))
            database.import(file)
            val shop = database.accountNamed("shop")

            suspend fun replayed(): Set<String> =
                database.testReads.entityReadsQueries
                    .historyForEntity(shop)
                    .awaitAsList()
                    .filter { it.fact in setOf("NAME", "IDENTIFIER", "OWNER") }
                    // The newest row about each one wins.
                    .associate { "${it.fact} ${it.value_}" to it.action }
                    .filterValues { it == "ADDED" }
                    .keys

            assertEquals(setOf("NAME Shop"), replayed())
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", TIME)
            val iban = TypedFact.AccountId(AccountIdentifier.Iban("GB00TEST"))
            database.addEntityFacts(shop, listOf(TypedFact.Owner(jo), iban, TypedFact.Name("The shop")), TIME)
            assertEquals(setOf("NAME Shop", "NAME The shop", "IDENTIFIER GB00TEST", "OWNER $jo"), replayed())
            assertTrue(database.integrityProblems().isEmpty())

            // One that a file says is refused, and one that only a person typed is deleted.
            database.removeEntityFact(shop, TypedFact.Name("The shop"), TIME)
            database.removeEntityFact(shop, TypedFact.Owner(jo), TIME)
            database.removeEntityFact(shop, iban, TIME)
            assertEquals(setOf("NAME Shop"), replayed())
            assertTrue(database.integrityProblems().isEmpty())

            assertTrue(database.changeFileSource(file.batch.source, SourceChange.REMOVE, TIME))
            assertTrue(database.integrityProblems().isEmpty())
            assertTrue(database.changeFileSource(file.batch.source, SourceChange.RESTORE, TIME))
            assertTrue(database.integrityProblems().isEmpty())
        }

    @Test
    fun `erasing a file takes the names that only it gave out of the history`() =
        edits { database ->
            val first = statement("A", payment("Current", "Shop", "-10"))
            database.import(first)
            database.import(statement("B", payment("Current", "Cafe", "-2")))
            val shop = database.accountNamed("shop")
            val current = database.accountNamed("current")

            suspend fun names(entity: Long) =
                database.testReads.entityReadsQueries
                    .historyForEntity(entity)
                    .awaitAsList()
                    .filter { it.fact == "NAME" }
                    .map { it.value_ }

            assertTrue(database.changeFileSource(first.batch.source, SourceChange.ERASE, TIME))
            assertTrue(names(shop).isEmpty(), names(shop).toString())
            assertTrue("Current" in names(current))
        }

    @Test
    fun `a write that forgets the history is found`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement("Bank", payment("Current", "Shop", "-10")))
                val shop = database.accountNamed("shop")
                database.transaction {
                    val change = database.insertTestChange(TIME.time.toString())
                    database.write.decisionsQueries.insertDecision(change)
                    val decision =
                        database.read.ledgerQueries
                            .lastId()
                            .awaitAsOne()
                    database.write.decisionsQueries.refuseEntityName(decision, shop, "shop")
                }
                assertEquals(listOf("A name does not match its history: $shop"), database.integrityProblems())
            }
        }

    @Test
    fun `nearly the same names are suggested until a person answers`() =
        edits { database ->
            database.import(statement("A", payment("Jo's Savings", "Shop", "-1")))
            database.import(statement("B", payment("Jos Savings", "Cafe", "-2")))
            database.import(statement("C", payment("Santander", "Bar", "-3")))
            database.import(statement("D", payment("Santandr", "Pub", "-4")))
            val [jos, josSavings, santander, santandr] =
                listOf("jo's savings", "jos savings", "santander", "santandr").map { database.accountNamed(it) }
            assertEquals(
                setOf(pair(jos, josSavings), pair(santander, santandr)),
                database
                    .suggestions()
                    .accounts
                    .map { it.first to it.second }
                    .toSet(),
            )
            assertTrue(database.suggestions().accounts.all { it.reason == SameAccountReason.NEARLY_SAME_NAME })
            database.refuseSameEntity(santandr, santander, TIME)
            assertIs<MergeOutcome.Merged>(database.mergeEntity(josSavings, jos, TIME))
            assertTrue(database.suggestions().accounts.isEmpty())
        }

    @Test
    fun `two names that keep matching as one are suggested`() =
        edits { database ->
            database.import(
                statement(
                    "Santander",
                    payment("Santander", "MONZO BANK", "-10", LocalDate(2026, 12, 1)),
                    payment("Santander", "MONZO BANK", "-20", LocalDate(2026, 12, 8), row = 2),
                ),
            )
            database.import(
                statement(
                    "Monzo",
                    payment("Monzo", "Santander", "10", LocalDate(2026, 12, 1)),
                    payment("Monzo", "Santander", "20", LocalDate(2026, 12, 8), row = 2),
                ),
            )
            val suggestion = database.suggestions().accounts.single()
            assertEquals(SameAccountReason.KEEP_MATCHING, suggestion.reason)
            val monzo = database.accountNamed("monzo")
            val monzoBank = database.accountNamed("monzo bank")
            assertEquals(pair(monzo, monzoBank), suggestion.first to suggestion.second)
            assertEquals(4, suggestion.records.size)
            assertIs<MergeOutcome.Merged>(database.mergeEntity(monzoBank, monzo, TIME))
            assertEquals(2, database.transactions().size)
            assertTrue(database.suggestions().accounts.isEmpty())
        }

    @Test
    fun `an asset is created and merged into another`() =
        edits { database ->
            database.import(statement("Bank", payment("Current", "Shop", "-10")))
            val gbp =
                database.read.entitiesQueries
                    .entitiesOfKind("ASSET")
                    .awaitAsList()
                    .single()
                    .id
            val pound = database.createEntity(EntityKind.ASSET, "Pound", TIME)
            database.addEntityFacts(pound, listOf(TypedFact.AssetId(AssetIdentifier.Ticker("QUID"))), TIME)
            assertIs<MergeOutcome.Merged>(database.mergeEntity(pound, gbp, TIME))
            assertEquals(gbp, database.entityDetails(pound).id)
            assertTrue(database.entityDetails(gbp).identifiers.contains("Ticker" to "QUID"))
        }

    private fun edits(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertTrue(database.integrityProblems().isEmpty(), database.integrityProblems().toString())
            }
        }

    private fun pair(
        first: Long,
        second: Long,
    ): Pair<Long, Long> = minOf(first, second) to maxOf(first, second)

    private suspend fun LedgerDatabase.import(file: FileBatch) = assertTrue(applyRequest(ImportRequest(listOf(file), TIME)).changed)

    private suspend fun LedgerDatabase.accountNamed(key: String): Long =
        this.testReads.entityReadsQueries
            .findEntityNames("ACCOUNT", key)
            .awaitAsOne()

    private suspend fun LedgerDatabase.shownNames(entity: Long): List<String> =
        this.testReads.entityReadsQueries
            .historyForEntity(entity)
            .awaitAsList()
            .filter { it.fact == "SHOWN_NAME" }
            .map { "${it.action} ${it.value_}" }

    private suspend fun LedgerDatabase.transactions(): List<Long> =
        this.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .sorted()

    private suspend fun LedgerDatabase.legs(): Set<Pair<String, String>> =
        this.testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .map { it.account to BigDecimal(it.amount).toString() }
            .toSet()

    private fun statement(
        source: String,
        vararg records: ImportRecord,
        producedAt: Instant = TIME.time,
    ): FileBatch {
        val rows = records.flatMap { it.lines.flatMap { line -> line.rows } }.distinct().associateWith { listOf("row") }
        return FileBatch(
            "$source.csv",
            rows,
            ImportBatch(SourceKey(source), producedAt = producedAt, reading = Reading(source), records = records.toList()),
            source.encodeToByteArray(),
        )
    }

    private fun payment(
        account: String,
        counterparty: String,
        amountText: String,
        date: LocalDate = LocalDate(2026, 12, 1),
        row: Int = 1,
    ): ImportRecord {
        val amount = BigDecimal(amountText)
        return ImportRecord(
            EventTime.DateOnly(date),
            "Payment",
            lines = listOf(line(Standing.Own, account, amount, row), line(Standing.Claimed, counterparty, -amount, row)),
        )
    }

    private fun line(
        standing: Standing,
        name: String,
        value: BigDecimal,
        row: Int,
    ): ImportLine =
        ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
            AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
            value,
            setOf(SourceRow(0, row)),
            listOf(Place.Cell(0, row, 0)),
        )
}
