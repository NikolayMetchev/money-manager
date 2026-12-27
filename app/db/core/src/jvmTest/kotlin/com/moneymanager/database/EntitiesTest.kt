package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.test.database.insertTestChange
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntitiesTest {
    @Test
    fun `account and person facts remain traceable when decisions are withdrawn`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = MoneyManagerDatabase(driver)
                val ledger = database.ledgerQueries
                val entities = database.entitiesQueries
                val decisions = database.decisionsQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                val change = database.insertTestChange("2026-12-01T00:00:00Z")

                entities.insertEntity("ACCOUNT", "Bank")
                val account = ledger.lastId().awaitAsOne()
                entities.insertAccount(account)
                entities.insertEntity("ACCOUNT", "Bank duplicate")
                val duplicate = ledger.lastId().awaitAsOne()
                entities.insertAccount(duplicate)
                entities.insertEntity("PERSON", "Jo")
                val person = ledger.lastId().awaitAsOne()
                entities.insertPerson(person)
                assertFails { entities.insertAccount(person) }

                entities.insertEntityRecord(source, "ACCOUNT")
                val accountRecord = ledger.lastId().awaitAsOne()
                entities.putRecordEntity(accountRecord, account)
                assertFails { entities.putRecordEntity(accountRecord, person) }
                entities.insertEntityRecord(source, "PERSON")
                val personRecord = ledger.lastId().awaitAsOne()
                entities.putRecordEntity(personRecord, person)
                entities.insertEntityFact(accountRecord)
                val name = ledger.lastId().awaitAsOne()
                entities.insertReportedName(name, "bank", "Bank")
                entities.insertEntityFact(personRecord)
                entities.insertReportedName(ledger.lastId().awaitAsOne(), "jo", "Jo")
                entities.insertEntityFact(accountRecord)
                val identifier = ledger.lastId().awaitAsOne()
                entities.insertIdentifierType("ACCOUNT", "IBAN", 0)
                val identifierType = ledger.lastId().awaitAsOne()
                entities.insertReportedIdentifier(identifier, identifierType, "GB123")
                entities.insertEntityFact(accountRecord)
                val owner = ledger.lastId().awaitAsOne()
                entities.insertOwner(owner, personRecord)
                entities.insertEntityFact(accountRecord)
                val passThrough = ledger.lastId().awaitAsOne()
                entities.insertThrough(passThrough, "BANK (.+)")
                assertEquals(account, entities.findEntityNames("ACCOUNT", "bank").awaitAsOne())
                assertEquals(account, entities.findEntityIdentifier(identifierType, "GB123").awaitAsOne())
                assertEquals(person, entities.ownersOf(account).awaitAsOne().person_id)
                assertEquals("BANK (.+)", entities.throughPatterns().awaitAsOne().pattern)

                ledger.insertRecord(source, "2026-12-01", "Payment")
                val record = ledger.lastId().awaitAsOne()
                ledger.insertLine(record, source, 0, "OWN", "Bank", "GBP", "25")
                val line = ledger.lastId().awaitAsOne()
                // The record kept what the source said and the conclusion is a separate account.
                entities.saveLineAccountRecord(line, accountRecord)
                entities.saveLineAccount(line, account)
                entities.saveThrough(line, 0, duplicate)
                assertEquals(accountRecord, entities.lineAccountRecord(line).awaitAsOne())
                assertEquals(account, entities.lineAccount(line).awaitAsOne())
                assertEquals(duplicate, entities.lineThrough(line).awaitAsOne())

                entities.addEntityHistory(change, account, "ADDED", "NAME", "Name", "Bank")
                val history = ledger.lastId().awaitAsOne()
                entities.linkEntityHistorySource(history, source)
                assertEquals(source, entities.sourcesForHistory(history).awaitAsOne())
                assertEquals("Bank", entities.historyForEntity(account).awaitAsOne().value_)

                // What a write of the engine would have kept: the other names, the identifier and the owner.
                for ([entity, fact, label, value] in listOf(
                    listOf(account.toString(), "IDENTIFIER", "IBAN", "GB123"),
                    listOf(account.toString(), "OWNER", "Owner", person.toString()),
                    listOf(person.toString(), "NAME", "Name", "Jo"),
                )) {
                    entities.addEntityHistory(change, entity.toLong(), "ADDED", fact, label, value)
                    entities.linkEntityHistorySource(ledger.lastId().awaitAsOne(), source)
                }

                decisions.insertDecision(change)
                val refuseName = ledger.lastId().awaitAsOne()
                decisions.refuseEntityName(refuseName, account, "bank")
                decisions.insertDecision(change)
                val refuseOwner = ledger.lastId().awaitAsOne()
                decisions.refuseAccountOwner(refuseOwner, account, person)
                decisions.insertDecision(change)
                val refuseIdentifier = ledger.lastId().awaitAsOne()
                decisions.refuseEntityIdentifier(refuseIdentifier, account, identifierType, "GB123")
                assertTrue(entities.namesOf(account).awaitAsList().isEmpty())
                assertTrue(entities.ownersOf(account).awaitAsList().isEmpty())
                assertTrue(entities.identifiersOf(account).awaitAsList().isEmpty())
                decisions.withdrawDecision(refuseName, change)
                decisions.withdrawDecision(refuseOwner, change)
                decisions.withdrawDecision(refuseIdentifier, change)
                assertEquals(name, entities.namesOf(account).awaitAsOne().fact_id)
                assertEquals(owner, entities.ownersOf(account).awaitAsOne().fact_id)
                assertEquals(identifier, entities.identifiersOf(account).awaitAsOne().fact_id)

                decisions.insertDecision(change)
                val merge = ledger.lastId().awaitAsOne()
                assertFails { decisions.mergeEntity(merge, duplicate, person) }
                decisions.mergeEntity(merge, duplicate, account)
                assertEquals(account, entities.mergeTarget(duplicate).awaitAsOne())
                decisions.insertDecision(change)
                val cycle = ledger.lastId().awaitAsOne()
                assertFails { decisions.mergeEntity(cycle, account, duplicate) }
                decisions.withdrawDecision(cycle, change)
                decisions.withdrawDecision(merge, change)
                assertNull(entities.mergeTarget(duplicate).awaitAsOneOrNull())
                assertEquals("Bank duplicate", entities.entityName(duplicate).awaitAsOne())

                decisions.insertDecision(change)
                decisions.setEntityPattern(ledger.lastId().awaitAsOne(), account, "BANK .*")
                decisions.insertDecision(change)
                decisions.setInstitutionName(ledger.lastId().awaitAsOne(), account, "Monzo", "bank")
                assertEquals(account, entities.namePatterns("ACCOUNT").awaitAsOne().entity_id)
                assertEquals(account, entities.institutionEntity("monzo", "bank", "ACCOUNT").awaitAsOne())

                database.sourceLifecycleQueries.removeSource(source, change)
                assertTrue(entities.namesOf(account).awaitAsList().isEmpty())
                assertTrue(entities.ownersOf(account).awaitAsList().isEmpty())
                assertTrue(entities.throughPatterns().awaitAsList().isEmpty())
                database.sourceLifecycleQueries.restoreSource(source)
                assertEquals(name, entities.namesOf(account).awaitAsOne().fact_id)
                // The synthetic line is only here to verify its account links.
                decisions.deleteCorrectedLine(line)
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }
}
