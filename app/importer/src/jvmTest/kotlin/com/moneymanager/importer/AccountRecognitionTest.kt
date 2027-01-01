package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.PersonIdentifier
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.Reading
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AccountRecognitionTest {
    @Test
    fun `different names and equivalent bank account identifiers resolve the same stored accounts`() =
        runTest {
            val bank = AccountRecord(listOf(Fact("Current")), listOf(Fact(AccountIdentifier.BankAccount("GB", "200000", "12345678"))))
            val bankAlias = AccountRecord(listOf(Fact("Current old")), listOf(Fact(AccountIdentifier.Iban("GB29 ABCD 2000 0012 3456 78"))))
            val saving = AccountRecord(listOf(Fact("Savings")), listOf(Fact(AccountIdentifier.Other("Bank account id", "saving"))))
            val savingAlias = AccountRecord(listOf(Fact("Deposit")), saving.identifiers)
            val outgoing = namedFile("Source A", bank, saving, "-25")
            val incoming = namedFile("Source B", savingAlias, bankAlias, "25")
            for (order in listOf(listOf(outgoing, incoming), listOf(incoming, outgoing))) {
                withInMemoryLedger { database ->
                    for (file in order) assertTrue(database.applyRequest(ImportRequest(listOf(file), TIME)).changed)
                    val records =
                        database.read.ledgerQueries
                            .matchedRecords()
                            .awaitAsList()
                    assertEquals(1, records.map { it.transaction_id }.distinct().size)
                    assertEquals(
                        setOf("Current", "Deposit"),
                        database.testReads.ledgerReadsQueries
                            .allLegs()
                            .awaitAsList()
                            .map { it.account }
                            .toSet(),
                    )
                    val entities = database.read.entitiesQueries
                    val testEntities = database.testReads.entityReadsQueries
                    val accounts = entities.entitiesOfKind("ACCOUNT").awaitAsList()
                    assertEquals(2, accounts.size)
                    assertEquals(
                        testEntities.findEntityNames("ACCOUNT", "current").awaitAsOne(),
                        testEntities.findEntityNames("ACCOUNT", "current old").awaitAsOne(),
                    )
                    assertTrue(database.integrityProblems().isEmpty())
                }
            }
        }

    @Test
    fun `ambiguous names have no account until an institution decision resolves them`() =
        runTest {
            withInMemoryLedger { database ->
                val first = AccountRecord(listOf(Fact("Savings")), listOf(Fact(AccountIdentifier.Other("Bank id", "A"))))
                val second = AccountRecord(listOf(Fact("Savings")), listOf(Fact(AccountIdentifier.Other("Bank id", "B"))))
                val merchant = AccountRecord(listOf(Fact("Shop")), emptyList())
                val unknownSavings = AccountRecord(listOf(Fact("Savings")), emptyList())
                val outgoing = namedFile("Santander file", merchant, unknownSavings, "-10", "Santander")
                val files =
                    listOf(namedFile("Savings A", first, merchant, "-25"), namedFile("Savings B", second, merchant, "-30"), outgoing)
                assertTrue(database.applyRequest(ImportRequest(files, TIME)).changed)
                val testEntities = database.testReads.entityReadsQueries
                val savings = testEntities.findEntityNames("ACCOUNT", "savings").awaitAsList()
                assertEquals(2, savings.size)
                assertNotEquals(savings[0], savings[1])
                val ledgerReads = database.read.ledgerQueries
                val testLedgerReads = database.testReads.ledgerReadsQueries
                assertTrue(testLedgerReads.allLegs().awaitAsList().any { it.account == "Unidentified" })
                database.transaction {
                    val change = database.insertTestChange(TIME.time.toString())
                    database.write.decisionsQueries.insertDecision(change)
                    database.write.decisionsQueries
                        .setInstitutionName(ledgerReads.lastId().awaitAsOne(), savings[0], "Santander", "savings")
                    database.refreshAccountRecognition(change)
                    database.replaceConclusions(database.concludeAll().counted, change)
                    database.keepFactHistory(change)
                }
                val claim =
                    database.read.ledgerQueries
                        .recordsForMatching(WORKED_OUT_SET_ASIDE, emptyList(), 0, emptyList())
                        .awaitAsList()
                        .single { it.checksum == outgoing.batch.source.value && it.standing == "CLAIMED" }
                assertEquals(savings[0], testEntities.lineAccount(claim.line_id).awaitAsOne())
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a statement has an account of its own when only payees share its name`() =
        runTest {
            fun payee(id: String) = AccountRecord(listOf(Fact("Card")), listOf(Fact(AccountIdentifier.Other("Payee id", id))))
            val bank = AccountRecord(listOf(Fact("Bank")), emptyList())
            val shop = AccountRecord(listOf(Fact("Shop")), emptyList())
            val card = namedFile("Card file", AccountRecord(listOf(Fact("Card")), emptyList()), shop, "-10")
            val files = listOf(card, namedFile("Bank A", bank, payee("A"), "-25"), namedFile("Bank B", bank, payee("B"), "-30"))
            for (order in listOf(files, files.reversed())) {
                withInMemoryLedger { database ->
                    for (file in order) assertTrue(database.applyRequest(ImportRequest(listOf(file), TIME)).changed)
                    val lines =
                        database.read.ledgerQueries
                            .recordsForMatching(WORKED_OUT_SET_ASIDE, emptyList(), 0, emptyList())
                            .awaitAsList()
                    val own = lines.single { it.checksum == card.batch.source.value && it.standing == "OWN" }
                    val claimed = lines.filter { it.checksum != card.batch.source.value && it.standing == "CLAIMED" }
                    val accounts =
                        (claimed + own).map {
                            database.testReads.entityReadsQueries
                                .lineAccount(it.line_id)
                                .awaitAsOne()
                        }
                    assertEquals(3, accounts.distinct().size)
                    assertTrue(database.integrityProblems().isEmpty())
                }
            }
        }

    @Test
    fun `owners and nested pass through accounts retain their source facts`() =
        runTest {
            withInMemoryLedger { database ->
                val owner = PersonRecord(listOf(Fact("Jo Bloggs")), listOf(Fact(PersonIdentifier("Bank user", "42"))))
                val bank = AccountRecord(listOf(Fact("Bank")), emptyList(), owners = listOf(Fact(owner)))
                val curve = AccountRecord(listOf(Fact("Curve")), emptyList(), through = listOf(Fact("CRV\\*(.+)")))
                val paypal = AccountRecord(listOf(Fact("PayPal")), emptyList(), through = listOf(Fact("(?:[A-Z]{3}\\*)?PAYPAL \\*(.+)")))
                val claim = AccountRecord(listOf(Fact("CRV*PAYPAL *Uber")), emptyList())
                val file = namedFile("Bank statement", bank, claim, "-20")
                val withPatterns = FileBatch(file.fileName, file.rows, file.batch.copy(entities = listOf(curve, paypal)), file.original)
                assertTrue(database.applyRequest(ImportRequest(listOf(withPatterns), TIME)).changed)
                val ledger = database.read.ledgerQueries
                val testLedger = database.testReads.ledgerReadsQueries
                assertEquals(
                    setOf("Bank", "Curve", "PayPal", "Uber"),
                    testLedger
                        .allLegs()
                        .awaitAsList()
                        .map { it.account }
                        .toSet(),
                )
                val entities = database.read.entitiesQueries
                val testEntities = database.testReads.entityReadsQueries
                val bankId = testEntities.findEntityNames("ACCOUNT", "bank").awaitAsOne()
                val personId = testEntities.findEntityNames("PERSON", "jo bloggs").awaitAsOne()
                assertEquals(personId, entities.ownersOf(bankId).awaitAsOne().person_id)
                val record =
                    ledger.recordsForMatching(WORKED_OUT_SET_ASIDE, emptyList(), 0, emptyList()).awaitAsList().single {
                        it.standing == "CLAIMED"
                    }
                assertEquals(
                    listOf(
                        testEntities.findEntityNames("ACCOUNT", "curve").awaitAsOne(),
                        testEntities.findEntityNames("ACCOUNT", "paypal").awaitAsOne(),
                    ),
                    testEntities.lineThrough(record.line_id).awaitAsList(),
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a bare name of an account that money passes through is that account`() =
        runTest {
            withInMemoryLedger { database ->
                val paypal = AccountRecord(listOf(Fact("PayPal")), emptyList(), through = listOf(Fact("PAYPAL \\*(.+)")))
                val bank = AccountRecord(listOf(Fact("Bank")), emptyList())
                val numbered =
                    AccountRecord(listOf(Fact("PAYPAL")), listOf(Fact(AccountIdentifier.BankAccount("GB", "235262", "64286847"))))
                val other = AccountRecord(listOf(Fact("PAYPAL")), listOf(Fact(AccountIdentifier.BankAccount("GB", "235262", "78959595"))))
                val bare = AccountRecord(listOf(Fact("PAYPAL")), emptyList())
                val uber = AccountRecord(listOf(Fact("Uber")), emptyList())
                val files =
                    listOf(
                        namedFile("PayPal statement", paypal, uber, "-10"),
                        namedFile("Bank by number", bank, numbered, "-20"),
                        namedFile("Bank by another number", bank, other, "-25"),
                        namedFile("Bank by name", bank, bare, "-30"),
                    )
                assertTrue(database.applyRequest(ImportRequest(files, TIME)).changed)
                val testEntities = database.testReads.entityReadsQueries
                val accounts =
                    database.read.ledgerQueries
                        .recordsForMatching(WORKED_OUT_SET_ASIDE, emptyList(), 0, emptyList())
                        .awaitAsList()
                        .filter {
                            it.checksum ==
                                files
                                    .last()
                                    .batch.source.value && it.standing == "CLAIMED"
                        }.map { testEntities.lineAccount(it.line_id).awaitAsOne() }
                val passThrough =
                    database.read.ledgerQueries
                        .recordsForMatching(WORKED_OUT_SET_ASIDE, emptyList(), 0, emptyList())
                        .awaitAsList()
                        .filter {
                            it.checksum ==
                                files
                                    .first()
                                    .batch.source.value && it.standing == "OWN"
                        }.map { testEntities.lineAccount(it.line_id).awaitAsOne() }
                assertEquals(passThrough, accounts)
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a person chosen pattern overrides pass through recognition`() =
        runTest {
            withInMemoryLedger { database ->
                val bank = AccountRecord(listOf(Fact("Bank")), emptyList())
                val taxi = AccountRecord(listOf(Fact("Taxi")), emptyList())
                assertTrue(database.applyRequest(ImportRequest(listOf(namedFile("First", bank, taxi, "-10")), TIME)).changed)
                val testEntities = database.testReads.entityReadsQueries
                val taxiId = testEntities.findEntityNames("ACCOUNT", "taxi").awaitAsOne()
                database.transaction {
                    val ledgerReads = database.read.ledgerQueries
                    database.write.decisionsQueries.insertDecision(database.insertTestChange(TIME.time.toString()))
                    database.write.decisionsQueries.setEntityPattern(ledgerReads.lastId().awaitAsOne(), taxiId, "PAYPAL .*")
                }
                val paypal = AccountRecord(listOf(Fact("PayPal")), emptyList(), through = listOf(Fact("PAYPAL \\*(.+)")))
                val claim = AccountRecord(listOf(Fact("PAYPAL *UBER")), emptyList())
                val input = namedFile("Second", bank, claim, "-20")
                val second = FileBatch(input.fileName, input.rows, input.batch.copy(entities = listOf(paypal)), input.original)
                assertTrue(database.applyRequest(ImportRequest(listOf(second), TIME)).changed)
                val line =
                    database.read.ledgerQueries.recordsForMatching(WORKED_OUT_SET_ASIDE, emptyList(), 0, emptyList()).awaitAsList().single {
                        it.checksum == second.batch.source.value && it.standing == "CLAIMED"
                    }
                assertEquals(taxiId, testEntities.lineAccount(line.line_id).awaitAsOne())
                assertTrue(testEntities.lineThrough(line.line_id).awaitAsList().isEmpty())
                assertEquals(taxiId, testEntities.findEntityNames("ACCOUNT", "taxi").awaitAsOne())
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a claim naming the account holder stays unidentified until an account is named`() =
        runTest {
            withInMemoryLedger { database ->
                val bank = AccountRecord(listOf(Fact("Bank")), emptyList())
                val jo = PersonRecord(listOf(Fact("Jo Bloggs")))
                val claim = AccountRecord(emptyList(), emptyList(), owners = listOf(Fact(jo)))
                val input = namedFile("Statement", bank, claim, "-10")
                val file =
                    FileBatch(
                        input.fileName,
                        input.rows,
                        input.batch.copy(reading = input.batch.reading.copy(holder = "Jo Bloggs")),
                        input.original,
                    )
                assertTrue(database.applyRequest(ImportRequest(listOf(file), TIME)).changed)
                assertEquals(
                    setOf("Bank", "Unidentified"),
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .map { it.account }
                        .toSet(),
                )
                assertEquals(
                    1,
                    database.read.entitiesQueries
                        .entitiesOfKind("PERSON")
                        .awaitAsList()
                        .size,
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    private fun namedFile(
        source: String,
        own: AccountRecord,
        claim: AccountRecord,
        amount: String,
        institution: String? = null,
    ): FileBatch {
        val input = file(source, "Counterparty", amount)
        val record = input.batch.records.single()
        val lines = record.lines.mapIndexed { index, line -> line.copy(account = LineAccount.Reported(if (index == 0) own else claim)) }
        val batch = input.batch.copy(reading = Reading(source, institution = institution), records = listOf(record.copy(lines = lines)))
        return FileBatch(input.fileName, input.rows, batch, input.original)
    }
}
