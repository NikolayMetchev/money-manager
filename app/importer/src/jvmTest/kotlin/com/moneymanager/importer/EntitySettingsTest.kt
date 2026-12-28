package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.accountLocationsInForce
import com.moneymanager.database.feeAccountsInForce
import com.moneymanager.database.saveHolidayCalendar
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.GoneAccount
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.test.database.read.testReads
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** What Accounts does to an account: made with all it has, and what it has only one of, with a history. */
class EntitySettingsTest {
    @Test
    fun `an account is made with a new owner and a number and a location in one change`() =
        changes { database ->
            val london = database.saveHolidayCalendar("London", TimeZone.UTC, emptySet())
            val card = TypedFact.AccountId(AccountIdentifier.CardLastFour("7721"))
            val create =
                Edit.Create(
                    EntityKind.ACCOUNT,
                    "Cash",
                    listOf(TypedFact.NewOwner("Jo Bloggs"), card),
                    listOf(Setting.Location(london), Setting.Detail("Branch", "York")),
                )
            database.save(ImportRequest(time = TIME, edits = listOf(create)))

            assertEquals(1, database.changes().size)
            val cash = database.entities(EntityKind.ACCOUNT).single()
            assertEquals("Jo Bloggs", database.entityDetails(cash.owners.single()).name)
            assertEquals(listOf("7721"), cash.identifiers.map { it.second })
            assertEquals(london, cash.location)
            assertEquals(mapOf("Branch" to "York"), cash.details)

            database.undoLast()
            assertEquals(emptyList(), database.entities(EntityKind.ACCOUNT))
            assertEquals(emptyList(), database.entities(EntityKind.PERSON))
        }

    @Test
    fun `a location and a detail have a history and are set back by an undo`() =
        changes { database ->
            val london = database.saveHolidayCalendar("London", TimeZone.UTC, emptySet())
            val paris = database.saveHolidayCalendar("Paris", TimeZone.UTC, emptySet())
            val account = database.createEntity(EntityKind.ACCOUNT, "Cash", TIME)
            database.set(account, Setting.Location(london), Setting.Detail("Branch", "Leeds"))
            database.set(account, Setting.Location(paris), Setting.Detail("branch", "York"))
            assertEquals(paris, database.accountLocationsInForce()[account])

            database.undoLast()
            assertEquals(london, database.entityDetails(account).location)
            assertEquals(mapOf("Branch" to "Leeds"), database.entityDetails(account).details)

            database.set(account, Setting.Location(null), Setting.Detail("Branch", null))
            assertNull(database.entityDetails(account).location)
            assertEquals(emptyMap(), database.entityDetails(account).details)
            assertEquals(
                listOf("ADDED $london", "REMOVED $london", "ADDED $paris", "REMOVED $paris", "ADDED $london", "REMOVED $london"),
                database.history(account, "LOCATION"),
            )
            val changes = database.changes().size
            database.set(account, Setting.Location(null))
            assertEquals(changes, database.changes().size)
        }

    @Test
    fun `a location and a detail of a merged account are used where the one that stays has none`() =
        changes { database ->
            val london = database.saveHolidayCalendar("London", TimeZone.UTC, emptySet())
            val paris = database.saveHolidayCalendar("Paris", TimeZone.UTC, emptySet())
            val current = database.createEntity(EntityKind.ACCOUNT, "Current", TIME)
            val old = database.createEntity(EntityKind.ACCOUNT, "Old current", TIME)
            database.set(old, Setting.Location(paris), Setting.Detail("Branch", "York"), Setting.Detail("Kind", "Savings"))
            database.set(current, Setting.Detail("Kind", "Current"))
            database.save(ImportRequest(time = TIME, edits = listOf(Edit.Merge(old, current))))

            assertEquals(paris, database.accountLocationsInForce()[current])
            assertEquals(mapOf("Branch" to "York", "Kind" to "Current"), database.entityDetails(current).details)
            database.set(current, Setting.Location(london))
            assertEquals(london, database.accountLocationsInForce()[current])
            database.undoLast()
            assertEquals(paris, database.accountLocationsInForce()[current])
        }

    @Test
    fun `a chosen fee account takes the fees and both accounts are then kept`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val current = database.account("Current")
            val shop = database.account("Shop")
            database.set(current, Setting.FeeAccount(shop))
            assertEquals(mapOf(current to shop), database.feeAccountsInForce())

            database.save(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("Current") to SourceChange.REMOVE)))
            assertEquals(setOf("Current", "Shop"), database.entities(EntityKind.ACCOUNT).map { it.name }.toSet())
            assertEquals(mapOf(current to shop), database.feeAccountsInForce())
            assertEquals(listOf("ADDED $shop"), database.history(current, "FEE_ACCOUNT"))
        }

    @Test
    fun `choosing another fee account is undone`() =
        changes { database ->
            val current = database.createEntity(EntityKind.ACCOUNT, "Current", TIME)
            val first = database.createEntity(EntityKind.ACCOUNT, "Bank charges", TIME)
            val second = database.createEntity(EntityKind.ACCOUNT, "Costs", TIME)
            database.set(current, Setting.FeeAccount(first))
            database.set(current, Setting.FeeAccount(second))
            assertEquals(second, database.entityDetails(current).feeAccount)
            database.undoLast()
            assertEquals(first, database.entityDetails(current).feeAccount)
            database.undoLast()
            assertNotNull(database.entityDetails(current).feeAccount, "An undo of an undo chooses it again")
        }

    @Test
    fun `a way through is added once and can be removed and said again`() =
        changes { database ->
            val curve = database.createEntity(EntityKind.ACCOUNT, "Curve", TIME)
            val through = TypedFact.Through("CRV\\*(.+)")
            database.addEntityFacts(curve, listOf(through), TIME)
            database.addEntityFacts(curve, listOf(through), TIME)
            assertEquals(listOf(curve to through.pattern), database.ways())

            database.save(ImportRequest(time = TIME, edits = listOf(Edit.RemoveFact(curve, through))))
            assertEquals(emptyList(), database.ways())
            database.undoLast()
            assertEquals(listOf(curve to through.pattern), database.ways())
        }

    @Test
    fun `balances and worth are of one account even if another has its name`() =
        changes { database ->
            val first = database.createEntity(EntityKind.ACCOUNT, "House", TIME)
            val second = database.createEntity(EntityKind.ACCOUNT, "House", TIME)
            val pound = database.createEntity(EntityKind.ASSET, "GBP", TIME)
            val at = Instant.parse("2026-06-01T00:00:00Z")
            val worth = RequestDecision.TypeWorth(first, pound, BigDecimal("350000"), at)
            database.save(ImportRequest(time = TIME, decisions = listOf(worth)))
            assertEquals(emptyList(), database.accountWorth(second))

            val typed =
                assertNotNull(
                    database
                        .accountWorth(first)
                        .single()
                        .newest.typed,
                )
            database.save(ImportRequest(time = TIME, sourceChanges = mapOf(typed to SourceChange.REMOVE)))
            assertEquals(emptyList(), database.accountWorth(first))
            database.undoLast()
            assertEquals(1, database.accountWorth(first).size)
        }

    @Test
    fun `the report says which balances change and which accounts go and where two met`() =
        changes { database ->
            val added = database.save(ImportRequest(listOf(file("Current", "Shop", "-10"), file("Other", "Cafe", "-5")), TIME))
            assertEquals(
                listOf("Cafe 0 5", "Current 0 -10", "Other 0 -5", "Shop 0 10"),
                added.balanceChanges.map { "${it.name} ${it.before} ${it.after}" },
            )
            val current = database.account("Current")
            val other = database.account("Other")
            val merged =
                database.previewRequest(ImportRequest(time = TIME, edits = listOf(Edit.Merge(other, current)))).report
            assertEquals(listOf("Current -10 -15", "Other -5 0"), merged.balanceChanges.map { "${it.name} ${it.before} ${it.after}" })
            assertEquals(listOf(GoneAccount(other, "Other")), merged.accountsGone)

            val refused = database.applyRequest(ImportRequest(time = TIME, edits = listOf(Edit.Merge(database.account("Shop"), current))))
            assertEquals(RequestStatus.REFUSED, refused.status)
            assertEquals(1, refused.metIn.size)
            assertTrue(refused.metIn.single() in database.transactions())
        }

    private suspend fun LedgerDatabase.set(
        account: Long,
        vararg settings: Setting,
    ) = save(ImportRequest(time = TIME, edits = settings.map { Edit.Set(account, it) }))

    private suspend fun LedgerDatabase.undoLast() = save(undoRequest(changes().last(), TIME))

    private suspend fun LedgerDatabase.ways(): List<Pair<Long, String>> =
        read.entitiesQueries
            .throughPatterns()
            .awaitAsList()
            .map { it.account_id to it.pattern }

    private suspend fun LedgerDatabase.history(
        entity: Long,
        fact: String,
    ): List<String> =
        testReads.entityReadsQueries
            .historyForEntity(entity)
            .awaitAsList()
            .filter { it.fact == fact }
            .map { "${it.action} ${it.value_}" }
}
