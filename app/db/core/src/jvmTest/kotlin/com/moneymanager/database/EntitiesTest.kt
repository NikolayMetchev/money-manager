package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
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
                val database = LedgerDatabase(driver)
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val entitiesReads = database.read.entitiesQueries
                val testEntitiesReads = database.testReads.entityReadsQueries
                val entitiesWrites = database.write.entitiesQueries
                val decisions = database.write.decisionsQueries
                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                val change = database.insertTestChange("2026-12-01T00:00:00Z")

                entitiesWrites.insertEntity("ACCOUNT", "Bank")
                val account = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertAccount(account)
                entitiesWrites.insertEntity("ACCOUNT", "Bank duplicate")
                val duplicate = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertAccount(duplicate)
                entitiesWrites.insertEntity("PERSON", "Jo")
                val person = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertPerson(person)
                assertFails { entitiesWrites.insertAccount(person) }

                entitiesWrites.insertEntityRecord(source, "ACCOUNT")
                val accountRecord = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.putRecordEntity(accountRecord, account)
                assertFails { entitiesWrites.putRecordEntity(accountRecord, person) }
                entitiesWrites.insertEntityRecord(source, "PERSON")
                val personRecord = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.putRecordEntity(personRecord, person)
                entitiesWrites.insertEntityFact(accountRecord)
                val name = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertReportedName(name, "bank", "Bank")
                entitiesWrites.insertEntityFact(personRecord)
                entitiesWrites.insertReportedName(ledgerReads.lastId().awaitAsOne(), "jo", "Jo")
                entitiesWrites.insertEntityFact(accountRecord)
                val identifier = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertIdentifierType("ACCOUNT", "IBAN", 0)
                val identifierType = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertReportedIdentifier(identifier, identifierType, "GB123")
                entitiesWrites.insertEntityFact(accountRecord)
                val owner = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertOwner(owner, personRecord)
                entitiesWrites.insertEntityFact(accountRecord)
                val passThrough = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertThrough(passThrough, "BANK (.+)")
                assertEquals(account, testEntitiesReads.findEntityNames("ACCOUNT", "bank").awaitAsOne())
                assertEquals(account, testEntitiesReads.findEntityIdentifier(identifierType, "GB123").awaitAsOne())
                assertEquals(person, entitiesReads.ownersOf(account).awaitAsOne().person_id)
                assertEquals("BANK (.+)", entitiesReads.throughPatterns().awaitAsOne().pattern)

                ledgerWrites.insertRecord(source, "2026-12-01", "Payment")
                val record = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertLine(record, source, 0, "OWN", "Bank", "GBP", "25")
                val line = ledgerReads.lastId().awaitAsOne()
                // The record kept what the source said and the conclusion is a separate account.
                entitiesWrites.saveLineAccountRecord(line, accountRecord)
                entitiesWrites.saveLineAccount(line, account)
                entitiesWrites.saveThrough(line, 0, duplicate)
                assertEquals(accountRecord, testEntitiesReads.lineAccountRecord(line).awaitAsOne())
                assertEquals(account, testEntitiesReads.lineAccount(line).awaitAsOne())
                assertEquals(duplicate, testEntitiesReads.lineThrough(line).awaitAsOne())

                entitiesWrites.addEntityHistory(change, account, "ADDED", "NAME", "Name", "Bank")
                val history = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.linkEntityHistorySource(history, source)
                assertEquals(source, testEntitiesReads.sourcesForHistory(history).awaitAsOne())
                assertEquals("Bank", testEntitiesReads.historyForEntity(account).awaitAsOne().value_)

                // What a write of the engine would have kept: the other names, the identifier and the owner.
                for ([entity, fact, label, value] in listOf(
                    listOf(account.toString(), "IDENTIFIER", "IBAN", "GB123"),
                    listOf(account.toString(), "OWNER", "Owner", person.toString()),
                    listOf(person.toString(), "NAME", "Name", "Jo"),
                )) {
                    entitiesWrites.addEntityHistory(change, entity.toLong(), "ADDED", fact, label, value)
                    entitiesWrites.linkEntityHistorySource(ledgerReads.lastId().awaitAsOne(), source)
                }

                decisions.insertDecision(change)
                val refuseName = ledgerReads.lastId().awaitAsOne()
                decisions.refuseEntityName(refuseName, account, "bank")
                decisions.insertDecision(change)
                val refuseOwner = ledgerReads.lastId().awaitAsOne()
                decisions.refuseAccountOwner(refuseOwner, account, person)
                decisions.insertDecision(change)
                val refuseIdentifier = ledgerReads.lastId().awaitAsOne()
                decisions.refuseEntityIdentifier(refuseIdentifier, account, identifierType, "GB123")
                assertTrue(entitiesReads.namesOf(account).awaitAsList().isEmpty())
                assertTrue(entitiesReads.ownersOf(account).awaitAsList().isEmpty())
                assertTrue(entitiesReads.identifiersOf(account).awaitAsList().isEmpty())
                decisions.withdrawDecision(refuseName, change)
                decisions.withdrawDecision(refuseOwner, change)
                decisions.withdrawDecision(refuseIdentifier, change)
                assertEquals(name, entitiesReads.namesOf(account).awaitAsOne().fact_id)
                assertEquals(owner, entitiesReads.ownersOf(account).awaitAsOne().fact_id)
                assertEquals(identifier, entitiesReads.identifiersOf(account).awaitAsOne().fact_id)

                decisions.insertDecision(change)
                val merge = ledgerReads.lastId().awaitAsOne()
                assertFails { decisions.mergeEntity(merge, duplicate, person) }
                decisions.mergeEntity(merge, duplicate, account)
                assertEquals(account, testEntitiesReads.mergeTarget(duplicate).awaitAsOne())
                decisions.insertDecision(change)
                val cycle = ledgerReads.lastId().awaitAsOne()
                assertFails { decisions.mergeEntity(cycle, account, duplicate) }
                decisions.withdrawDecision(cycle, change)
                decisions.withdrawDecision(merge, change)
                assertNull(testEntitiesReads.mergeTarget(duplicate).awaitAsOneOrNull())
                assertEquals("Bank duplicate", entitiesReads.entityName(duplicate).awaitAsOne())

                decisions.insertDecision(change)
                decisions.setEntityPattern(ledgerReads.lastId().awaitAsOne(), account, "BANK .*")
                decisions.insertDecision(change)
                decisions.setInstitutionName(ledgerReads.lastId().awaitAsOne(), account, "Monzo", "bank")
                assertEquals(account, entitiesReads.namePatterns("ACCOUNT").awaitAsOne().entity_id)
                assertEquals(account, testEntitiesReads.institutionEntity("monzo", "bank", "ACCOUNT").awaitAsOne())

                database.write.sourceLifecycleQueries.removeSource(source, change)
                assertTrue(entitiesReads.namesOf(account).awaitAsList().isEmpty())
                assertTrue(entitiesReads.ownersOf(account).awaitAsList().isEmpty())
                assertTrue(entitiesReads.throughPatterns().awaitAsList().isEmpty())
                database.write.sourceLifecycleQueries.restoreSource(source)
                assertEquals(name, entitiesReads.namesOf(account).awaitAsOne().fact_id)
                // The synthetic line is only here to verify its account links.
                decisions.deleteCorrectedLine(line)
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }
}
