package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withInMemoryLedger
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
import com.moneymanager.core.model.TransactionIdentifier
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class ComparisonsTest {
    @Test
    fun `a comparison makes no transactions and is compared with ours through accounts of the same name`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            assertEquals(2, database.transactionCount())
            assertEquals(BigDecimal("-107"), database.monzoBalance())

            val report = database.compare(KOINLY)
            assertEquals(listOf("External"), report.unlinked)
            val pair = report.compared.pairs.single()
            assertTrue(pair.agrees)
            assertEquals(BigDecimal("-100"), pair.theirs.single().amount)
            assertEquals(listOf(BigDecimal("-40")), report.compared.onlyTheirs.map { it.amount })
            assertEquals(listOf(BigDecimal("-7")), report.compared.onlyOurs.map { it.amount })
        }

    @Test
    fun `the newest source decides each moment it covers and the report says what stops counting`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, SPAM, CAFE)), TIME)).requireSaved()
            assertEquals(
                listOf(BigDecimal("-5"), BigDecimal("-40")),
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .map { it.amount },
            )

            val spam = database.oldRecord(SPAM)
            val report = database.applyRequest(ImportRequest(listOf(koinly("new", PRODUCED + 1.hours, CARD, CAFE)), TIME)).requireSaved()
            assertEquals(listOf(spam), report.comparisonRecordsHidden)
            assertEquals(
                listOf(BigDecimal("-40")),
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .map { it.amount },
            )

            // Removing the newer source brings the older one back.
            database.applyRequest(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("new") to SourceChange.REMOVE))).requireSaved()
            assertEquals(
                2,
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs.size,
            )
        }

    @Test
    fun `an adopted event counts as claims and a newer export of it keeps the adoption`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val cafe = database.oldRecord(CAFE)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Adopt(cafe)))).requireSaved()
            assertEquals(3, database.transactionCount())
            assertEquals(BigDecimal("-147"), database.monzoBalance())
            assertTrue(
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .isEmpty(),
            )

            database.applyRequest(ImportRequest(listOf(koinly("new", PRODUCED + 1.hours, CARD, CAFE)), TIME)).requireSaved()
            assertEquals(3, database.transactionCount())
            assertEquals(BigDecimal("-147"), database.monzoBalance())

            // A newer export without it takes it away.
            database.applyRequest(ImportRequest(listOf(koinly("newest", PRODUCED + 2.hours, CARD, LATE)), TIME)).requireSaved()
            assertEquals(2, database.transactionCount())
            assertEquals(BigDecimal("-107"), database.monzoBalance())
        }

    @Test
    fun `carried decisions use the first eligible visible record whether by identifier or by movement`() {
        val identifier = TransactionIdentifier("Reference", "one")
        val older = ComparisonRecord(1, 1, PRODUCED, CARD.time - 1.days, setOf(identifier), emptyList())
        val hidden = ComparisonRecord(2, 2, PRODUCED + 1.hours, CARD.time, setOf(identifier), emptyList())
        val sameMovement = ComparisonRecord(3, 3, PRODUCED + 2.hours, CARD.time, emptySet(), emptyList())
        val sameIdentifier = ComparisonRecord(4, 4, PRODUCED + 3.hours, CARD.time + 1.days, setOf(identifier), emptyList())

        val byMovement = newestWins(listOf(older, hidden, sameMovement, sameIdentifier))
        assertEquals(listOf(older, sameMovement, sameIdentifier), byMovement.first)
        assertEquals(mapOf(3L to listOf(2L)), byMovement.second)
        val byIdentifier = newestWins(listOf(older, hidden, sameIdentifier, sameMovement))
        assertEquals(listOf(older, sameIdentifier, sameMovement), byIdentifier.first)
        assertEquals(mapOf(4L to listOf(2L)), byIdentifier.second)
    }

    @Test
    fun `a person links accounts or says they are none of ours`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val shop = database.shop()
            val link = RequestDecision.LinkComparisonAccount(KOINLY, "External", shop)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(link))).requireSaved()
            val linked = database.compare(KOINLY)
            assertEquals(emptyList(), linked.unlinked)
            assertEquals(2, linked.compared.pairs.size)

            val none = RequestDecision.NoComparisonAccount(KOINLY, "Monzo")
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(none))).requireSaved()
            val refused = database.compare(KOINLY)
            assertEquals(emptyList(), refused.unlinked)
            assertEquals(1, refused.compared.pairs.size)
            assertEquals(listOf(BigDecimal("40")), refused.compared.onlyTheirs.map { it.amount })
        }

    @Test
    fun `a person ignores one of theirs or says it agrees with one of ours`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val cafe = database.oldRecord(CAFE)
            val agree = RequestDecision.SameEvent(cafe, database.bankRecord(SNACK), same = true)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(agree))).requireSaved()
            assertEquals(2, database.transactionCount())
            val agreed = database.compare(KOINLY).compared
            assertEquals(2, agreed.pairs.count { it.agrees })
            assertEquals(emptyList(), agreed.onlyTheirs)

            val void = RequestDecision.Void(cafe, "Not ours")
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(void))).requireSaved()
            val ignored = database.compare(KOINLY)
            assertEquals(listOf(cafe), ignored.ignored)
            // Ours is compared only within the moments their counted records cover, so the snack is no longer listed.
            assertEquals(1, ignored.compared.pairs.size)
            assertEquals(emptyList(), ignored.compared.onlyOurs)
        }

    @Test
    fun `a comparison names nothing of ours and is told apart from our own files`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(koinly("old", PRODUCED, CAFE)), TIME)).requireSaved()
            assertEquals(emptyList(), database.entitiesQueries.entitiesOfKind("ACCOUNT").awaitAsList())
            val blank =
                koinly("blank", PRODUCED, CAFE).let { FileBatch(it.fileName, it.rows, it.batch.copy(comparison = " "), it.original) }
            assertEquals(listOf("A comparison needs a name"), database.applyRequest(ImportRequest(listOf(blank), TIME)).problems)
            assertEquals(
                listOf("No comparison Accointing"),
                runCatching { database.compare("Accointing") }.exceptionOrNull()?.message.let(::listOf),
            )
        }

    private class Event(
        val time: Instant,
        val description: String,
        val account: String,
        val amount: String,
        val other: String,
    )

    private fun bank() = file("bank", null, PRODUCED, listOf(CARD.paidToShop(), SNACK))

    private fun koinly(
        name: String,
        producedAt: Instant,
        vararg events: Event,
    ) = file(name, KOINLY, producedAt, events.toList())

    private fun Event.paidToShop() = Event(time, description, account, amount, "Shop")

    private fun file(
        name: String,
        comparison: String?,
        producedAt: Instant,
        events: List<Event>,
    ): FileBatch {
        val records =
            events.mapIndexed { index, event ->
                val row = index + 1
                ImportRecord(
                    EventTime.Exact(event.time),
                    event.description,
                    lines =
                        listOf(
                            line(Standing.Own, event.account, BigDecimal(event.amount), row),
                            line(Standing.Claimed, event.other, -BigDecimal(event.amount), row),
                        ),
                )
            }
        return FileBatch(
            "$name.csv",
            records.indices.associate { SourceRow(0, it + 1) to listOf(events[it].description) },
            ImportBatch(SourceKey(name), comparison, producedAt, Reading(name), records = records),
            name.encodeToByteArray(),
        )
    }

    private fun line(
        standing: Standing,
        account: String,
        amount: BigDecimal,
        row: Int,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
        GBP,
        amount,
        setOf(SourceRow(0, row)),
        listOf(Place.Cell(0, row, 0)),
    )

    private fun ledger(test: suspend (MoneyManagerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun MoneyManagerDatabase.recordOf(
        file: String,
        description: String,
    ): Long {
        val source =
            reportQueries
                .reportSources()
                .awaitAsList()
                .single { it.name == "$file.csv" }
                .source_id
        return reportQueries
            .reportRecords()
            .awaitAsList()
            .single { it.source_id == source && it.description == description }
            .id
    }

    private suspend fun MoneyManagerDatabase.oldRecord(event: Event) = this.recordOf("old", event.description)

    private suspend fun MoneyManagerDatabase.bankRecord(event: Event) = this.recordOf("bank", event.description)

    private suspend fun MoneyManagerDatabase.shop(): Long =
        this.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .single { it.name == "Shop" }
            .id

    private suspend fun MoneyManagerDatabase.monzoBalance(): BigDecimal =
        this.ledgerQueries
            .allLegs()
            .awaitAsList()
            .filter { it.account == "Monzo" }
            .fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) }

    private suspend fun MoneyManagerDatabase.transactionCount(): Int =
        this.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .size

    private companion object {
        const val KOINLY = "Koinly"
        val TIME = Instant.parse("2026-12-10T00:00:00Z")
        val PRODUCED = Instant.parse("2026-12-05T00:00:00Z")
        val START = Instant.parse("2026-12-01T09:00:00Z")
        val CARD = Event(START, "Card", "Monzo", "-100", "External")
        val SNACK = Event(START + 2.hours, "Snack", "Monzo", "-7", "Cafe")
        val SPAM = Event(START + 12.hours, "Spam", "Monzo", "-5", "External")
        val CAFE = Event(START + 1.days, "Cafe", "Monzo", "-40", "External")
        val LATE = Event(START + 2.days, "Late", "Monzo", "-1", "External")
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
    }
}
