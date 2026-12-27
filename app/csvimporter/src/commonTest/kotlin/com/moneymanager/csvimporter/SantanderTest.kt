package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Standing
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

/** The built-in Santander QIF strategy, on the texts Santander writes in a statement's payee. */
class SantanderTest {
    @Test
    fun `a card payment is to the merchant and says when it was posted`() =
        runTest {
            val record = read("CARD PAYMENT TO VANGUARD,7.32 GBP, RATE 1.00/GBP ON 27-03-2021, 7.32", "-7.32")
            assertEquals(listOf("Santander" to "-7.32", "VANGUARD" to "7.32"), record.amounts())
            assertEquals("Card payment", record.attributes["Transaction type"])
            assertEquals("27-03-2021", record.attributes["Posted date"])
            assertNull(record.other().owner())
        }

    @Test
    fun `a direct debit is to the payee with its reference and mandate`() =
        runTest {
            val record = read("DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS REF 3746-935125-04002, MANDATE NO 0013, 1352.23", "-1352.23")
            assertEquals("AMERICAN EXPRESS", record.other().accountName())
            assertEquals("Direct debit", record.attributes["Transaction type"])
            assertEquals("3746-935125-04002", record.attributes["Reference"])
            assertEquals("0013", record.attributes["Mandate"])
            assertNull(record.other().owner())
        }

    @Test
    fun `a faster payment received is from a person`() =
        runTest {
            val record = read("FASTER PAYMENTS RECEIPT REF.OLGA FROM ZAKHARENKO O, 250.00", "250.00")
            assertEquals(listOf("ZAKHARENKO O" to "-250", "Santander" to "250"), record.amounts())
            assertEquals("ZAKHARENKO O", record.other().owner())
            assertEquals("Faster payment in", record.attributes["Transaction type"])
        }

    @Test
    fun `a faster payment received without a reference still names the sender`() =
        runTest {
            assertEquals("NIKOLAY METCHEV", read("FASTER PAYMENTS RECEIPT  FROM NIKOLAY METCHEV, 1000.00", "1000.00").other().owner())
        }

    @Test
    fun `a bill payment by faster payment is to a person with its reference`() =
        runTest {
            val record = read("BILL PAYMENT VIA FASTER PAYMENT TO JASMINA KRUMOVA REFERENCE CLEANING , MANDATE NO 1, 27.00GBP", "-27.00")
            assertEquals("JASMINA KRUMOVA", record.other().accountName())
            assertEquals("JASMINA KRUMOVA", record.other().owner())
            assertEquals("Bill payment", record.attributes["Transaction type"])
            assertEquals("CLEANING", record.attributes["Reference"])
            assertEquals("1", record.attributes["Mandate"])
        }

    @Test
    fun `a bank giro credit is from the name in its reference and not from a person`() =
        runTest {
            val record = read("BANK GIRO CREDIT REF HMRC CHILD BENEFIT, METCHEVNIKOL850001, 84.60", "84.60")
            assertEquals("HMRC CHILD BENEFIT", record.other().accountName())
            assertEquals("Bank giro credit", record.attributes["Transaction type"])
            assertNull(record.other().owner())
        }

    @Test
    fun `the monthly account fee is a fee of the account`() =
        runTest {
            val record = read("MONTHLY ACCOUNT FEE, 5.00GBP", "-5.00")
            assertEquals(LineAccount.FeeOf(0), record.other().account)
            assertEquals("Account fee", record.attributes["Transaction type"])
        }

    @Test
    fun `a pended payment to someone is to them and not a fee`() =
        runTest {
            val record = read("PENDED PAYMENT TO JOHN SMITH, 12.00GBP", "-12.00")
            assertEquals("JOHN SMITH", record.other().accountName())
            assertEquals("JOHN SMITH", record.other().owner())
        }

    @Test
    fun `any other pended text is a fee of the account`() =
        runTest {
            assertEquals(LineAccount.FeeOf(0), read("PENDED CHARGE, 3.00GBP", "-3.00").other().account)
        }

    @Test
    fun `the description leaves out the amount at its end`() =
        runTest {
            assertEquals(
                "FASTER PAYMENTS RECEIPT REF.OLGA FROM ZAKHARENKO O",
                read("FASTER PAYMENTS RECEIPT REF.OLGA FROM ZAKHARENKO O, 250.00", "250.00").description,
            )
        }

    @Test
    fun `a payee no pattern knows is the other account as it is written`() =
        runTest {
            val record = read("SOME UNKNOWN NARRATIVE", "-10.00")
            assertEquals("SOME UNKNOWN NARRATIVE", record.other().accountName())
            assertNull(record.attributes["Transaction type"])
            assertNull(record.other().owner())
        }

    @Test
    fun `a statement is recognised by the words of Santander and one of another bank is not`() =
        runTest {
            assertIs<FileReading.Read>(readQif(listOf("DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS REF X, MANDATE NO 1, 5.00" to "-5.00")))
            assertEquals(FileReading.NotRecognised, readQif(listOf("Tesco" to "-5.00")))
            // A card statement's "PAYMENT RECEIVED" is not a Paym.
            assertEquals(FileReading.NotRecognised, readQif(listOf("PAYMENT RECEIVED - THANK YOU" to "500.00")))
        }

    private suspend fun read(
        payee: String,
        amount: String,
    ): ImportRecord {
        // A statement is recognised by any of its rows, so another one of Santander's goes with the row being read.
        val reading = assertIs<FileReading.Read>(readQif(listOf(payee to amount, "CASH WITHDRAWAL AT ATM, 10.00" to "-10.00")))
        assertEquals("Santander QIF", reading.file.batch.reading.strategy)
        assertEquals(emptyList(), reading.file.batch.unread)
        return reading.file.batch.records
            .first()
    }

    private suspend fun readQif(rows: List<Pair<String, String>>): FileReading {
        val qif = santanderQif(rows.map { [payee, amount] -> Triple("27/03/2021", amount, payee) })
        return readFile(SourceFile("statement.qif", qif, SANTANDER), NOW)
    }

    private fun ImportRecord.other(): ImportLine = lines.single { it.standing == Standing.Claimed }

    private fun ImportLine.owner(): String? =
        (account as? LineAccount.Reported)
            ?.record
            ?.owners
            ?.singleOrNull()
            ?.value
            ?.names
            ?.single()
            ?.value

    private companion object {
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
        val SANTANDER = AccountRecord(listOf(Fact("Santander")), emptyList())
    }
}

/** A Santander QIF statement of these rows: date, amount and payee. */
internal fun santanderQif(rows: List<Triple<String, String, String>>): ByteArray =
    buildString {
        appendLine("!Type:Bank")
        for ([date, amount, payee] in rows) {
            appendLine("D$date")
            appendLine("T$amount")
            appendLine("P$payee")
            appendLine("^")
        }
    }.encodeToByteArray()
