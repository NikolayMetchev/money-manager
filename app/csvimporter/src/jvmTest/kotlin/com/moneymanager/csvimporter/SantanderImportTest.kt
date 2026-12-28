package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** A Santander statement imported: its counterparties and its people. */
class SantanderImportTest {
    @Test
    fun `each counterparty is one account and a person who was paid owns theirs`() =
        runTest {
            withInMemoryLedger { database ->
                assertEquals(RequestStatus.SAVED, database.import().status)
                val queries = database.read.entitiesQueries
                val accounts = queries.entitiesOfKind("ACCOUNT").awaitAsList()
                assertEquals(
                    setOf(
                        "Santander",
                        "VANGUARD",
                        "AMERICAN EXPRESS",
                        "ZAKHARENKO O",
                        "NIKOLAY METCHEV",
                        "JASMINA KRUMOVA",
                        "Santander Fees",
                    ),
                    accounts.map { it.name }.toSet(),
                )
                assertEquals(
                    setOf("ZAKHARENKO O", "NIKOLAY METCHEV", "JASMINA KRUMOVA"),
                    queries
                        .entitiesOfKind("PERSON")
                        .awaitAsList()
                        .map { it.name }
                        .toSet(),
                )
                assertEquals(
                    setOf("ZAKHARENKO O", "NIKOLAY METCHEV", "JASMINA KRUMOVA"),
                    accounts.filter { queries.ownersOf(it.id).awaitAsList().isNotEmpty() }.map { it.name }.toSet(),
                )
            }
        }

    @Test
    fun `a payment to a company names no person`() =
        runTest {
            withInMemoryLedger { database ->
                val payees = listOf("ACME WIDGETS LTD", "ACME TRADING UK LIM", "Acme Payments Limited", "ANNA LIM", "SAM PLCY")
                val rows =
                    payees.map { Triple("27/03/2021", "-25.00", "BILL PAYMENT VIA FASTER PAYMENT TO $it REFERENCE X , MANDATE NO 1") }
                val read = readFile(SourceFile("santander.qif", santanderQif(rows), SANTANDER), AT) as FileReading.Read
                assertEquals(RequestStatus.SAVED, database.applyRequest(ImportRequest(listOf(read.file), AT.onTestDevice())).status)
                val queries = database.read.entitiesQueries
                assertEquals(
                    (payees + "Santander").toSet(),
                    queries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList()
                        .map { it.name }
                        .toSet(),
                )
                assertEquals(
                    setOf("ANNA LIM", "SAM PLCY"),
                    queries
                        .entitiesOfKind("PERSON")
                        .awaitAsList()
                        .map { it.name }
                        .toSet(),
                )
            }
        }

    @Test
    fun `the same statement again changes nothing`() =
        runTest {
            withInMemoryLedger { database ->
                database.import()
                val legs =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                val accounts =
                    database.read.entitiesQueries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList()
                assertEquals(RequestStatus.SAVED, database.import().status)
                assertEquals(
                    legs,
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList(),
                )
                assertEquals(
                    accounts,
                    database.read.entitiesQueries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList(),
                )
            }
        }

    @Test
    fun `a name a person gave an account takes the payment the payee is read as`() =
        runTest {
            withInMemoryLedger { database ->
                val revolut = database.createEntity(EntityKind.ACCOUNT, "Revolut", AT.onTestDevice())
                database.addEntityFacts(revolut, listOf(TypedFact.Name("Revolut FROM Nikolay Metchev")), AT.onTestDevice())
                val payment = "FASTER PAYMENTS RECEIPT REF.Sent from Revolut FROM Nikolay Metchev, 250.00"
                val file = SourceFile("santander.qif", santanderQif(listOf(Triple("27/03/2021", "250.00", payment))), SANTANDER)
                val read = readFile(file, AT) as FileReading.Read
                assertEquals(RequestStatus.SAVED, database.applyRequest(ImportRequest(listOf(read.file), AT.onTestDevice())).status)
                val names =
                    database.read.entitiesQueries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList()
                        .map { it.name }
                assertEquals(setOf("Revolut", "Santander"), names.toSet())
                assertEquals(
                    mapOf("Revolut" to "-250", "Santander" to "250"),
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .associate { it.account to it.amount },
                )
            }
        }

    @Test
    fun `the monthly fee goes to the fee account named after the account while it has none`() =
        runTest {
            withInMemoryLedger { database ->
                val fee = "MAINTAINING THE ACCOUNT - MONTHLY FEE, 5.00"
                val file = SourceFile("santander.qif", santanderQif(listOf(Triple("05/03/2021", "-5.00", fee))), SANTANDER)
                val read = readFile(file, AT) as FileReading.Read
                assertEquals(RequestStatus.SAVED, database.applyRequest(ImportRequest(listOf(read.file), AT.onTestDevice())).status)
                assertEquals(
                    mapOf("Santander" to "-5", "Santander Fees" to "5"),
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .associate { it.account to it.amount },
                )
            }
        }

    private suspend fun LedgerDatabase.import() =
        applyRequest(ImportRequest(listOf((readFile(STATEMENT, AT) as FileReading.Read).file), AT.onTestDevice()))

    private companion object {
        val AT = Instant.parse("2026-12-19T00:00:00Z")
        val SANTANDER = AccountRecord(listOf(Fact("Santander")), emptyList())
        val STATEMENT =
            SourceFile(
                "santander.qif",
                santanderQif(
                    listOf(
                        "27/03/2021" to "-7.32" to "CARD PAYMENT TO VANGUARD,7.32 GBP, RATE 1.00/GBP ON 27-03-2021, 7.32",
                        "28/03/2021" to "-10.00" to "CARD PAYMENT TO VANGUARD,10.00 GBP, RATE 1.00/GBP ON 28-03-2021, 10.00",
                        "01/03/2021" to "-1352.23" to
                            "DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS REF 3746-935125-04002, MANDATE NO 0013, 1352.23",
                        "02/03/2021" to "250.00" to "FASTER PAYMENTS RECEIPT REF.OLGA FROM ZAKHARENKO O, 250.00",
                        "03/03/2021" to "1000.00" to "FASTER PAYMENTS RECEIPT  FROM NIKOLAY METCHEV, 1000.00",
                        "04/03/2021" to "-27.00" to
                            "BILL PAYMENT VIA FASTER PAYMENT TO JASMINA KRUMOVA REFERENCE CLEANING , MANDATE NO 1, 27.00",
                        "05/03/2021" to "-5.00" to "MAINTAINING THE ACCOUNT - MONTHLY FEE, 5.00",
                    ).map { [dateAmount, payee] -> Triple(dateAmount.first, dateAmount.second, payee) },
                ),
                SANTANDER,
            )
    }
}
