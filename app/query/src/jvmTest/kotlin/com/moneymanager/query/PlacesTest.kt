package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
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
import com.moneymanager.domain.model.accounts.AccountCriteria
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountRef
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.NameMatch
import com.moneymanager.domain.model.accounts.OwnerRef
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.MergeOutcome
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.categorise
import com.moneymanager.importer.createCategory
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.entities
import com.moneymanager.importer.mergeEntity
import com.moneymanager.importer.renameEntity
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.onTestDevice
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

private val AT = Instant.parse("2026-12-01T00:00:00Z")

/** What each place shows of a ledger that the engine made from one statement. */
class PlacesTest {
    private fun imported(block: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                database.applyRequest(ImportRequest(listOf(statement()), AT.onTestDevice())).requireSaved()
                block(database)
            }
        }

    /** The statement of Current: a payment to a shop, and pay received. */
    private fun statement(): FileBatch {
        val pounds = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))

        fun line(
            standing: Standing,
            account: String,
            amount: String,
            row: Int,
        ) = ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
            pounds,
            BigDecimal(amount),
            setOf(SourceRow(0, row)),
            listOf(Place.Cell(0, row, 1)),
        )
        val records =
            listOf("Shop" to "-12.50", "Employer" to "100").mapIndexed { index, [other, amount] ->
                ImportRecord(
                    EventTime.DateOnly(LocalDate(2026, 3, index + 1)),
                    "To do with $other",
                    lines =
                        listOf(
                            line(Standing.Own, "Current", amount, index + 1),
                            line(Standing.Claimed, other, (BigDecimal.ZERO - BigDecimal(amount)).toString(), index + 1),
                        ),
                )
            }
        return FileBatch(
            "current.csv",
            records.indices.associate { SourceRow(0, it + 1) to listOf("Current", "${it + 1}") },
            ImportBatch(SourceKey("current"), producedAt = AT, reading = Reading("Bank"), records = records),
            "current".encodeToByteArray(),
        )
    }

    private suspend fun LedgerDatabase.account(name: String) =
        this.repositories.accounts
            .snapshot()
            .resolveAccount(AccountRef.Name(NameMatch.Substring(name)))

    @Test
    fun `accounts named only by a removed file disappear and return with the same ids`(): Unit =
        imported { database ->
            val before =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .map { it.account.key }
                    .toSet()
            val typed = database.createEntity(EntityKind.ACCOUNT, "Typed", AT.onTestDevice())
            database
                .applyRequest(
                    ImportRequest(time = AT.onTestDevice(), sourceChanges = mapOf(SourceKey("current") to SourceChange.REMOVE)),
                ).requireSaved()
            assertEquals(
                setOf(AccountKey.Linked(typed)),
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .map { it.account.key }
                    .toSet(),
            )
            assertEquals(listOf(typed), database.entities(EntityKind.ACCOUNT).map { it.id })
            assertEquals(1L, StatusQueries(database).status().counts.accounts)
            database
                .applyRequest(
                    ImportRequest(time = AT.onTestDevice(), sourceChanges = mapOf(SourceKey("current") to SourceChange.RESTORE)),
                ).requireSaved()
            assertEquals(
                before + AccountKey.Linked(typed),
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .map { it.account.key }
                    .toSet(),
            )
        }

    @Test
    fun `asking for a person keeps what their accounts had`(): Unit =
        imported { database ->
            val current = (database.account("Current").account.key as AccountKey.Linked).id
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", AT.onTestDevice())
            database.addEntityFacts(current, listOf(TypedFact.Owner(jo)), AT.onTestDevice())

            assertEquals(
                setOf(current),
                database.repositories.accounts.accountsOwnedBy(setOf(jo)),
            )
            val queries = TransactionQueries(database)
            val theirs = TransactionFilter(people = setOf(jo))
            assertEquals(2, queries.page(theirs, limit = 10).rows.size)
            assertEquals(queries.totals(), queries.totals(theirs))
            val march = listOf(DateSpan(LocalDate(2026, 3, 1), LocalDate(2026, 3, 31)))
            val spending = SpendingQueries(database)
            assertEquals(spending.periods(march), spending.periods(march, setOf(jo)))
            assertEquals(emptyList(), queries.page(TransactionFilter(asset = AssetKey.Named("XYZ")), limit = 10).rows)
        }

    @Test
    fun `owners are followed through merges of accounts and people`(): Unit =
        imported { database ->
            suspend fun id(name: String) = (database.account(name).account.key as AccountKey.Linked).id
            val current = id("Current")
            val shop = id("Shop")
            val employer = id("Employer")
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", AT.onTestDevice())
            val joanna = database.createEntity(EntityKind.PERSON, "Joanna Bloggs", AT.onTestDevice())
            val old = database.createEntity(EntityKind.ACCOUNT, "Old shop", AT.onTestDevice())
            database.addEntityFacts(current, listOf(TypedFact.Owner(joanna)), AT.onTestDevice())
            database.addEntityFacts(old, listOf(TypedFact.Owner(joanna)), AT.onTestDevice())
            assertIs<MergeOutcome.Merged>(database.mergeEntity(joanna, jo, AT.onTestDevice()))
            assertIs<MergeOutcome.Merged>(database.mergeEntity(old, shop, AT.onTestDevice()))
            database.renameEntity(employer, "Shop", AT.onTestDevice())

            val accounts = database.repositories.accounts
            assertEquals(mapOf(current to setOf(jo), shop to setOf(jo), old to setOf(jo)), accounts.owners())
            assertEquals(setOf(current, shop), accounts.accountsOwnedBy(setOf(jo)))
            assertEquals("Jo Bloggs", accounts.toldApart()[shop])
            assertEquals(
                setOf(jo),
                SourceQueries(database)
                    .coverage()
                    .accounts
                    .single { it.id == current }
                    .owners,
            )
        }

    @Test
    fun `accounts of one name are told apart by their numbers`(): Unit =
        imported { database ->
            val shop = (database.account("Shop").account.key as AccountKey.Linked).id
            val employer = (database.account("Employer").account.key as AccountKey.Linked).id

            fun number(digits: String) = TypedFact.AccountId(AccountIdentifier.BankAccount("GB", "000000", digits))
            database.addEntityFacts(shop, listOf(number("00001111")), AT.onTestDevice())
            database.addEntityFacts(employer, listOf(number("00002222")), AT.onTestDevice())
            database.renameEntity(employer, "Shop", AT.onTestDevice())

            val told = database.repositories.accounts.toldApart()
            assertEquals(mapOf(shop to "··1111", employer to "··2222"), told)
            assertSame(told, database.repositories.accounts.toldApart())
        }

    @Test
    fun `account reads are shared until a change commits`(): Unit =
        imported { database ->
            val employer = (database.account("Employer").account.key as AccountKey.Linked).id
            val accounts = database.repositories.accounts
            val snapshot = accounts.snapshot()
            val statements = accounts.statementAccounts()

            assertSame(snapshot, database.repositories.accounts.snapshot())
            assertSame(statements, database.repositories.accounts.statementAccounts())

            database.transaction {
                database.renameEntity(employer, "New Employer", AT.onTestDevice())
                assertTrue(accounts.snapshot().accounts.any { it.account.name == "New Employer" })
                rollback()
            }

            assertSame(snapshot, accounts.snapshot())

            database.renameEntity(employer, "New Employer", AT.onTestDevice())
            val renamed = accounts.snapshot()
            assertTrue(renamed.accounts.any { it.account.name == "New Employer" })
            assertSame(renamed, database.repositories.accounts.snapshot())
        }

    @Test
    fun `accounts carry their balances, owners and older names`(): Unit =
        imported { database ->
            val current = database.account("Current")
            assertEquals(listOf("GBP" to "87.5"), current.balances.map { it.asset.symbol to it.value.toString() })
            assertTrue(current.own)
            assertEquals(false, database.account("Shop").own)
            val id = (current.account.key as AccountKey.Linked).id
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", AT.onTestDevice())
            database.addEntityFacts(id, listOf(TypedFact.Owner(jo)), AT.onTestDevice())
            database.renameEntity(id, "Main", AT.onTestDevice())
            val renamed = database.account("Main")
            assertEquals(listOf("Jo Bloggs"), renamed.owners.map { it.name })
            assertEquals(listOf("Current"), renamed.otherNames)
            val snapshot = database.repositories.accounts.snapshot()
            assertEquals(listOf(renamed), snapshot.filter(AccountCriteria(owners = setOf(OwnerRef.Name("jo bloggs")))))
            assertEquals(
                listOf("Main"),
                database.repositories.people
                    .people()
                    .single()
                    .accounts
                    .map { it.name },
            )
        }

    @Test
    fun `a comparison source keeps accounts apart from ours`(): Unit =
        imported { database ->
            database.write.reconciliationQueries.insertComparison("Koinly")
            val comparison =
                database.read.reconciliationQueries
                    .allComparisons()
                    .awaitAsList()
                    .single()
            database.write.reconciliationQueries.addComparisonAccount(comparison.id, "Current")
            val snapshot = database.repositories.accounts.snapshot()
            val current = snapshot.filter(AccountCriteria()).single { it.account.name == "Current" }
            assertNull(current.comparison)
            val theirs = snapshot.filter(AccountCriteria(includeComparison = true)).single { it.comparison != null }
            assertEquals("Current" to "Koinly", theirs.account.name to theirs.comparison)
            assertEquals(listOf("Koinly"), CheckQueries(database).comparisons())
        }

    @Test
    fun `a transaction shows its records and leads to the marked cells`(): Unit =
        imported { database ->
            val row = TransactionQueries(database).page(limit = 10).rows.last()
            val detail = assertNotNull(DetailQueries(database).transaction(row.id))
            assertEquals("2026-03-01", detail.date)
            val record = detail.records.single()
            assertEquals("current.csv" to SourceKind.FILE, record.source.name to record.source.kind)
            assertEquals(detail.legs.map { it.leg.id }.toSet(), record.lines.mapNotNull { it.leg }.toSet())
            val own = detail.legs.single { it.leg.account.name == "Current" }.leg
            val evidence = DetailQueries(database).evidence(own.id).single()
            val cells =
                evidence.rows
                    .single()
                    .cells
            assertEquals(listOf("Current" to false, "1" to true), cells.map { it.value to it.marked })
            assertNull(DetailQueries(database).transaction(999))
        }

    @Test
    fun `sources list their rows and what became of them`(): Unit =
        imported { database ->
            val sources = SourceQueries(database)
            val file = sources.list(10).single { it.kind == SourceKind.FILE }
            assertEquals(2L to "2026-03-02", file.records to file.lastDate)
            assertEquals("Bank", file.strategy)
            val first = sources.rows(file.id, 1).single()
            assertEquals(listOf("Current", "1"), first.cells)
            assertTrue(first.outcomes.all { it.transaction != null })
            assertEquals(2L, sources.rows(file.id, 5, RowPosition(first.sheet, first.row)).single().row)
        }

    @Test
    fun `history lists what each change altered`(): Unit =
        imported { database ->
            val history = HistoryQueries(database)
            val change = history.changes(10).last()
            assertEquals(listOf("current.csv"), change.sourceNames)
            assertEquals("Test computer", change.device)
            val detail = history.change(change.id)
            assertTrue(detail.entities.any { it.name == "Shop" })
            assertTrue(detail.made.isNotEmpty())
            assertEquals(emptyList(), detail.transactions, "What it made had no version before")
            val before = history.changes(10, before = change.id)
            assertEquals(emptyList(), before)
        }

    @Test
    fun `spending leaves out what only moved and splits by category`(): Unit =
        imported { database ->
            val food = database.createCategory("Food", null, AT.onTestDevice())
            val shop = TransactionQueries(database).page(limit = 10).rows.last()
            database.categorise(listOf(database.recordIn(shop.id)), food, AT.onTestDevice())
            val spending = SpendingQueries(database)
            val lines = spending.period(LocalDate(2026, 3, 1), LocalDate(2026, 3, 31))
            assertEquals(
                listOf(Triple(food, "0", "12.5"), Triple(null, "100", "0")),
                lines.map { Triple(it.category, it.cameIn.toString(), it.wentOut.toString()) },
            )
            assertEquals(
                listOf("Food"),
                database.repositories.categories
                    .nodes()
                    .map { it.name },
            )
            assertEquals("Food", DetailQueries(database).transaction(shop.id)?.category?.name)
        }

    @Test
    fun `the other places are empty when there is nothing to show`(): Unit =
        imported { database ->
            assertEquals(emptyList(), ToDoQueries(database).questions(LocalDate(2026, 3, 1)))
            assertEquals(PayOverview(emptyList(), emptyList(), emptyList()), PayQueries(database).overview(LocalDate(2026, 1, 1)))
            assertEquals(emptyList(), CheckQueries(database).statementBalances())
            assertEquals(emptyList(), CheckQueries(database).statementBalances(1))
            assertEquals(emptyList(), CheckQueries(database).worth(1))
            assertEquals(emptyList(), CheckQueries(database).comparisons())
            val setup = SetupQueries(database)
            assertEquals(
                listOf("GBP"),
                database.repositories.assets
                    .assets()
                    .map { it.symbol },
            )
            assertEquals(emptyList(), setup.strategies())
            assertEquals(emptyList(), setup.connections())
            assertEquals(emptyList(), setup.folders())
            assertEquals(emptyList(), OrderQueries(database).orders(1))
            assertNull(setup.defaults().currency)
        }
}
