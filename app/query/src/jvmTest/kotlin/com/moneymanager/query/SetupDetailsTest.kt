package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createCategory
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.onTestDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** What Set-up shows of people, assets and categories. */
class SetupDetailsTest {
    @Test
    fun `a person has the payments between their accounts that are not ours and ours`() =
        engineLedger { database ->
            val sams =
                ImportLine(
                    Standing.Claimed,
                    LineAccount.Reported(
                        AccountRecord(listOf(Fact("Sam Bloggs")), emptyList(), listOf(Fact(PersonRecord(listOf(Fact("Sam")))))),
                    ),
                    asset("GBP"),
                    BigDecimal("280"),
                    setOf(SourceRow(0, 1)),
                    listOf(Place.Cell(0, 1, 0)),
                )
            database.import(
                statement(
                    "bank",
                    listOf(
                        record("2025-03-01", "Holiday", own("Current", "-280"), sams),
                        record("2025-04-01", "Tickets", own("Current", "120"), sams.copy(amount = BigDecimal("-120"))),
                        payment("2025-05-01", "Shop", "5"),
                    ),
                ),
            )
            val sam =
                database.repositories.people
                    .peopleToArrange()
                    .single()
                    .id
            val theirs =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .first { it.account.name == "Sam Bloggs" }
                    .account.key

            val person = assertNotNull(database.repositories.people.person(sam))
            assertEquals(listOf(theirs), person.accounts.map { it.account.key })
            assertEquals(listOf("-120", "280"), person.payments.map { it.amount.toString() })
            assertEquals(listOf("2025-04-01", "2025-03-01"), person.payments.map { it.date })
        }

    @Test
    fun `an asset has what our accounts hold of it and one merged into another is that one`() =
        engineLedger { database ->
            database.import(statement("bank", listOf(payment("2025-03-01", "Shop", "12.50"))))
            val pounds =
                database.repositories.assets
                    .assetsHeld()
                    .single()
            assertEquals(0, pounds.held.compareTo(BigDecimal("-12.50")))

            val other = database.createEntity(EntityKind.ASSET, "Sterling", NOW.onTestDevice())
            database
                .applyRequest(
                    ImportRequest(time = NOW.onTestDevice(), edits = listOf(Edit.Merge(other, pounds.asset.id))),
                ).requireSaved()
            assertEquals(
                listOf(pounds.asset.id),
                database.repositories.assets
                    .assetsHeld()
                    .map { it.asset.id },
            )
            val detail = assertNotNull(database.repositories.assets.asset(other))
            assertEquals(pounds.asset.id, detail.id)
            assertEquals(listOf("Sterling"), detail.names.map { it.name })
            assertEquals(listOf("Sterling"), detail.merged.map { it.name })
        }

    @Test
    fun `a category counts the payments of those inside it`() =
        engineLedger { database ->
            val spending = database.createCategory("Spending", null, NOW.onTestDevice())
            database.createCategory("Food", spending, NOW.onTestDevice())
            val categories = database.repositories.categories.categories()
            assertEquals(listOf(0, 0), categories.map { it.payments })
            assertEquals(spending, categories.first { it.name == "Food" }.parent)
        }
}
