package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.saveHolidayCalendar
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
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
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.test.database.read.testReads
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What Set-up does: favourites, what an asset is and is shown as, categories and the weekends of locations. */
class SetupEditsTest {
    @Test
    fun `a favourite is set and cleared with a history that an undo takes back`() =
        changes { database ->
            val sam = database.createEntity(EntityKind.PERSON, "Sam", TIME)
            database.set(sam, Setting.Favourite(true))
            assertTrue(database.favourite(sam))
            val changes = database.changes().size
            database.set(sam, Setting.Favourite(true))
            assertEquals(changes, database.changes().size)

            database.set(sam, Setting.Favourite(false))
            assertEquals(false, database.favourite(sam))
            database.undoLast()
            assertTrue(database.favourite(sam))
        }

    @Test
    fun `a person who stays after a merge is a favourite if the other one was and can stop being one`() =
        changes { database ->
            val sam = database.createEntity(EntityKind.PERSON, "Sam", TIME)
            val other = database.createEntity(EntityKind.PERSON, "S Bloggs", TIME)
            database.set(other, Setting.Favourite(true))
            database.save(ImportRequest(time = TIME, edits = listOf(Edit.Merge(other, sam))))

            database.set(sam, Setting.Favourite(false))
            assertEquals(false, database.favourite(sam))
            assertEquals(false, database.favourite(other))
        }

    @Test
    fun `an account is no favourite`() =
        changes { database ->
            val cash = database.createEntity(EntityKind.ACCOUNT, "Cash", TIME)
            val report = database.applyRequest(ImportRequest(time = TIME, edits = listOf(Edit.Set(cash, Setting.Favourite(true)))))
            assertEquals(RequestStatus.REFUSED, report.status)
        }

    @Test
    fun `an asset has the kind and decimals chosen last and an undo goes back`() =
        changes { database ->
            val coin = database.createEntity(EntityKind.ASSET, "Coin", TIME)
            database.choose(coin, TypedFact.Kind(AssetKind.CRYPTO), TypedFact.Decimals(8))
            database.choose(coin, TypedFact.Kind(AssetKind.SECURITY), TypedFact.Decimals(2))
            val second = database.changes().last()
            assertEquals("SECURITY" to 2L, database.kindAndDecimals(coin))
            database.choose(coin, TypedFact.Kind(AssetKind.CRYPTO))
            assertEquals("CRYPTO" to 2L, database.kindAndDecimals(coin))

            database.undoLast()
            assertEquals("SECURITY" to 2L, database.kindAndDecimals(coin))
            database.save(database.undoRequest(second, TIME))
            assertEquals("CRYPTO" to 8L, database.kindAndDecimals(coin))
        }

    @Test
    fun `an asset is shown as the code chosen until an undo`() =
        changes { database ->
            val codes = listOf("BTC", "XBT").map { TypedFact.AssetId(AssetIdentifier.Ticker(it)) }
            val bitcoin = database.createEntity(EntityKind.ASSET, "Bitcoin", TIME, codes)
            val before = database.symbol(bitcoin)
            val type =
                database.read.entitiesQueries
                    .entityIdentifierTypes("ASSET")
                    .awaitAsOne()
                    .name

            database.save(ImportRequest(time = TIME, edits = listOf(Edit.ShowAs(bitcoin, type, "XBT"))))
            assertEquals("XBT", database.symbol(bitcoin))
            database.undoLast()
            assertEquals(before, database.symbol(bitcoin))

            val unknown = ImportRequest(time = TIME, edits = listOf(Edit.ShowAs(bitcoin, type, "DOGE")))
            assertEquals(RequestStatus.REFUSED, database.applyRequest(unknown).status)
        }

    @Test
    fun `removing a category moves those inside it up and an undo moves them back`() =
        changes { database ->
            val spending = database.createCategory("Spending", null, TIME)
            val food = database.createCategory("Food", spending, TIME)
            val coffee = database.createCategory("Coffee", food, TIME)
            val beans = database.createCategory("Beans", coffee, TIME)
            val shops = database.createCategory("Shops", food, TIME)

            database.removeCategory(food, null, TIME)
            assertEquals(spending, database.parentOf(coffee))
            assertEquals(spending, database.parentOf(shops))
            assertEquals(coffee, database.parentOf(beans))

            database.undoLast()
            assertEquals(food, database.parentOf(coffee))
            assertEquals(food, database.parentOf(shops))
            assertEquals(coffee, database.parentOf(beans))

            database.undoLast()
            assertEquals(spending, database.parentOf(coffee))
            assertEquals(spending, database.parentOf(shops))
            assertEquals(
                null,
                database.read.categoriesQueries
                    .categoryById(food)
                    .awaitAsOneOrNull(),
            )
        }

    @Test
    fun `an undone removal leaves a category where it was moved since and survives a later rename above`() =
        changes { database ->
            val spending = database.createCategory("Spending", null, TIME)
            val food = database.createCategory("Food", spending, TIME)
            val coffee = database.createCategory("Coffee", food, TIME)
            val tea = database.createCategory("Tea", food, TIME)
            val removal = database.removeCategory(food, null, TIME)
            database.editCategory(tea, "Tea", null, TIME)
            database.editCategory(spending, "Costs", null, TIME)

            database.save(database.undoRequest(removal, TIME))
            assertEquals(food, database.parentOf(coffee))
            assertEquals(null, database.parentOf(tea))
        }

    @Test
    fun `a category and the one above it removed together both come back`() =
        changes { database ->
            val spending = database.createCategory("Spending", null, TIME)
            val food = database.createCategory("Food", spending, TIME)
            val coffee = database.createCategory("Coffee", food, TIME)
            val beans = database.createCategory("Beans", coffee, TIME)
            val removals = listOf(Edit.RemoveCategory(food, null), Edit.RemoveCategory(coffee, null))
            database.save(ImportRequest(time = TIME, edits = removals))
            assertEquals(spending, database.parentOf(beans))

            database.undoLast()
            assertEquals(spending, database.parentOf(food))
            assertEquals(food, database.parentOf(coffee))
            assertEquals(coffee, database.parentOf(beans))
        }

    @Test
    fun `a category is not removed if one inside it would meet its namesake`() =
        changes { database ->
            val food = database.createCategory("Food", null, TIME)
            database.createCategory("Coffee", food, TIME)
            database.createCategory("coffee", null, TIME)
            val failed = runCatching { database.removeCategory(food, null, TIME) }
            assertTrue(failed.isFailure)
        }

    @Test
    fun `business days are counted with the weekend of each account`() =
        changes { database ->
            // Thursday the third and Wednesday the ninth: four business days apart with Saturday and Sunday off.
            database.save(ImportRequest(listOf(transfer("Here", "There", "-10", 3), transfer("There", "Here", "10", 9)), TIME))
            assertEquals(2, database.transactionCount())

            val gulf = database.saveHolidayCalendar("Gulf", TimeZone.UTC, emptySet(), setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY))
            database.set(database.account("Here"), Setting.Location(gulf))
            assertEquals(1, database.transactionCount())
            database.undoLast()
            assertEquals(2, database.transactionCount())
        }

    @Test
    fun `a place that works every day has more business days`() =
        changes { database ->
            database.save(ImportRequest(listOf(transfer("Here", "There", "-10", 3), transfer("There", "Here", "10", 8)), TIME))
            assertEquals(1, database.transactionCount())

            val always = database.saveHolidayCalendar("Always", TimeZone.UTC, emptySet(), emptySet())
            for (name in listOf("Here", "There")) database.set(database.account(name), Setting.Location(always))
            assertEquals(2, database.transactionCount())
        }

    private suspend fun LedgerDatabase.set(
        entity: Long,
        setting: Setting,
    ) = save(ImportRequest(time = TIME, edits = listOf(Edit.Set(entity, setting))))

    private suspend fun LedgerDatabase.choose(
        asset: Long,
        vararg facts: TypedFact,
    ) = save(ImportRequest(time = TIME, edits = listOf(Edit.AddFacts(asset, facts.toList()))))

    private suspend fun LedgerDatabase.undoLast() = save(undoRequest(changes().last(), TIME))

    private suspend fun LedgerDatabase.favourite(person: Long): Boolean = read.entitiesQueries.isFavourite(listOf(person)).awaitAsOne()

    private suspend fun LedgerDatabase.kindAndDecimals(asset: Long): Pair<String, Long> =
        read.assetsQueries.kindOf(asset).awaitAsOne() to testReads.entityReadsQueries.decimalsOf(asset).awaitAsOne()

    private suspend fun LedgerDatabase.symbol(asset: Long): String = read.assetsQueries.assetSymbol(asset).awaitAsOne()

    private suspend fun LedgerDatabase.parentOf(category: Long): Long? = read.categoriesQueries.categoryParent(category).awaitAsOneOrNull()

    private suspend fun LedgerDatabase.transactionCount(): Int =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .size

    private fun transfer(
        account: String,
        counterparty: String,
        amountText: String,
        day: Int,
    ): FileBatch {
        val row = SourceRow(0, 1)
        val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
        val amount = BigDecimal(amountText)

        fun line(
            standing: Standing,
            name: String,
            value: BigDecimal,
        ) = ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
            asset,
            value,
            setOf(row),
            listOf(Place.Cell(0, 1, 0)),
        )
        val record =
            ImportRecord(
                EventTime.DateOnly(LocalDate(2026, 12, day)),
                "Transfer",
                lines = listOf(line(Standing.Own, account, amount), line(Standing.Claimed, counterparty, -amount)),
            )
        return FileBatch(
            "$account.csv",
            mapOf(row to listOf(amountText)),
            ImportBatch(SourceKey(account), producedAt = TIME.time, reading = Reading(account), records = listOf(record)),
            "$account $day".encodeToByteArray(),
        )
    }
}
