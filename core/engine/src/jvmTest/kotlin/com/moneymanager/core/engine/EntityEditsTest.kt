package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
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
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
            assertEquals("Holidays", database.entitiesQueries.entityName(account).awaitAsOne())
            assertEquals(
                listOf("ADDED Holiday fund", "REMOVED Holiday fund", "ADDED Holidays"),
                database.shownNames(account),
            )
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
                database.entitiesQueries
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
            assertEquals("Current", database.entitiesQueries.entityName(current).awaitAsOne())
            assertEquals(listOf("Card last four" to "7721"), database.entityDetails(current).identifiers)
            assertNull(database.entitiesQueries.findEntityNames("ACCOUNT", "shop").awaitAsOneOrNull())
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
                database.entitiesQueries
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
                database.decisionsQueries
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
            assertNull(database.entitiesQueries.findEntityNames("ACCOUNT", "spare").awaitAsOneOrNull())
            val history =
                database.entitiesQueries
                    .historyForEntity(spare)
                    .awaitAsList()
                    .map { "${it.action} ${it.fact}" }
            assertEquals("REMOVED SHOWN_NAME", history.last())
            assertTrue("REMOVED PATTERN" in history)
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
                database.entitiesQueries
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

    private fun edits(test: suspend (MoneyManagerDatabase) -> Unit) =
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

    private suspend fun MoneyManagerDatabase.import(file: FileBatch) = assertTrue(applyRequest(ImportRequest(listOf(file), TIME)).changed)

    private suspend fun MoneyManagerDatabase.accountNamed(key: String): Long =
        this.entitiesQueries.findEntityNames("ACCOUNT", key).awaitAsOne()

    private suspend fun MoneyManagerDatabase.shownNames(entity: Long): List<String> =
        this.entitiesQueries
            .historyForEntity(entity)
            .awaitAsList()
            .filter { it.fact == "SHOWN_NAME" }
            .map { "${it.action} ${it.value_}" }

    private suspend fun MoneyManagerDatabase.transactions(): List<Long> =
        this.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .sorted()

    private suspend fun MoneyManagerDatabase.legs(): Set<Pair<String, String>> =
        this.ledgerQueries
            .allLegs()
            .awaitAsList()
            .map { it.account to BigDecimal(it.amount).toString() }
            .toSet()

    private fun statement(
        source: String,
        vararg records: ImportRecord,
    ): FileBatch {
        val rows = records.flatMap { it.lines.flatMap { line -> line.rows } }.distinct().associateWith { listOf("row") }
        return FileBatch(
            "$source.csv",
            rows,
            ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(source), records = records.toList()),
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
