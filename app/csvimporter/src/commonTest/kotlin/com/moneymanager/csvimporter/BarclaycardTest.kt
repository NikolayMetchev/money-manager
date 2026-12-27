package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Standing
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class BarclaycardTest {
    @Test
    fun `CSV purchases and refunds use the opposite sign to the amount column`() =
        runTest {
            val records =
                csv(
                    "01/01/2025,1234,10.00,Shopping,EXAMPLE SHOP  ADDITIONAL DETAILS",
                    "02/01/2025,1234,-4.00,Shopping,EXAMPLE SHOP",
                )
            assertEquals(listOf("-10", "4"), records.map { it.ownAmount() })
            assertEquals("EXAMPLE SHOP", records[0].description)
            assertEquals("EXAMPLE SHOP  ADDITIONAL DETAILS", records[0].attributes["barclaycard-memo"])
            assertEquals("EXAMPLE SHOP", records[1].description)
        }

    @Test
    fun `CSV payments leave the paying account unnamed`() =
        runTest {
            val record = csv("01/01/2025,1234,-15.00,Payment received,Payment by direct debit").single()
            assertEquals("15", record.ownAmount())
            val account = assertIs<LineAccount.Reported>(record.lines.single { it.standing == Standing.Claimed }.account)
            assertTrue(account.record.names.isEmpty())
        }

    @Test
    fun `OFX purchases are identified by FITID and payments leave the payer unnamed`() =
        runTest {
            val reading =
                ofx(
                    transaction("20250101000000001", "-10", "EXAMPLE SHOP", "1234"),
                    transaction("20250102000000001", "15", "Payment by direct debit", ""),
                )
            val records = assertIs<FileReading.Read>(reading).file.batch.records
            assertEquals(listOf("-10", "15"), records.map { it.ownAmount() })
            assertEquals("EXAMPLE SHOP", records[0].description)
            assertEquals("20250101000000001", records[0].identifiers.single().value)
            val account = assertIs<LineAccount.Reported>(records[1].lines.single { it.standing == Standing.Claimed }.account)
            assertTrue(account.record.names.isEmpty())
        }

    @Test
    fun `a different institution's FITID does not recognise as Barclaycard`() =
        runTest {
            assertEquals(FileReading.NotRecognised, ofx(transaction("bank-123", "-5", "SHOP", "1234")))
        }

    @Test
    fun `OFX keeps the foreign purchase and the included fee in their currencies`() =
        runTest {
            val reading =
                ofx(
                    transaction("20250101000000001", "-9", "SHOP", "1234/10.00 EURO FRANCE"),
                    transaction("20250102000000001", "-12", "SHOP", "1234/15.00 U.S. DOLLAR GREAT BRITAIN Transaction Fee £0.50"),
                )
            val batch = assertIs<FileReading.Read>(reading).file.batch
            assertTrue(batch.unread.isEmpty())
            val first = batch.records[0]
            assertEquals("-9", first.ownAmount())
            val euro = first.lines.single { it.standing == Standing.Claimed }
            assertEquals("10", euro.amount.toString())
            assertEquals(
                AssetIdentifier.CurrencyCode("EUR"),
                euro.asset.identifiers
                    .single()
                    .value,
            )
            assertTrue(first.lines.all { it.exchanged })
            val second = batch.records[1]
            assertEquals("-12", second.ownAmount())
            val dollar = second.lines.single { it.standing == Standing.Claimed && it.exchanged }
            assertEquals("15", dollar.amount.toString())
            assertEquals(
                AssetIdentifier.CurrencyCode("USD"),
                dollar.asset.identifiers
                    .single()
                    .value,
            )
            val fee = second.lines.single { it.account is LineAccount.FeeOf }
            assertEquals("0.5", fee.amount.toString())
            assertEquals(
                AssetIdentifier.CurrencyCode("GBP"),
                fee.asset.identifiers
                    .single()
                    .value,
            )
        }

    @Test
    fun `OFX sterling memo is not an exchange and foreign refunds reverse the foreign amount`() =
        runTest {
            val reading =
                ofx(
                    transaction("20250101000000001", "-9", "SHOP", "1234/9.00 POUND STERLING GREAT BRITAIN"),
                    transaction("20250102000000001", "12", "SHOP", "1234/15.00 U.S. DOLLAR GREAT BRITAIN"),
                )
            val batch = assertIs<FileReading.Read>(reading).file.batch
            assertTrue(batch.unread.isEmpty())
            val first = batch.records[0]
            assertTrue(first.lines.none { it.exchanged })
            assertEquals(
                "9",
                first.lines
                    .single { it.standing == Standing.Claimed }
                    .amount
                    .toString(),
            )
            val second = batch.records[1]
            assertEquals("12", second.ownAmount())
            assertEquals(
                "-15",
                second.lines
                    .single { it.standing == Standing.Claimed }
                    .amount
                    .toString(),
            )
        }

    private suspend fun csv(vararg rows: String): List<ImportRecord> {
        val content = (listOf("Date,Account/Card No,Amount,Subcategory,Memo") + rows).joinToString("\n")
        val reading = assertIs<FileReading.Read>(readFile(SourceFile("statement.csv", content.encodeToByteArray()), NOW))
        assertEquals("Barclaycard CSV", reading.file.batch.reading.strategy)
        assertTrue(
            reading.file.batch.unread
                .isEmpty(),
        )
        return reading.file.batch.records
    }

    private suspend fun ofx(vararg transactions: String): FileReading {
        val content =
            """
            OFXHEADER:100
            DATA:OFXSGML
            VERSION:102
            SECURITY:NONE
            ENCODING:UTF-8
            CHARSET:NONE
            COMPRESSION:NONE
            OLDFILEUID:NONE
            NEWFILEUID:NONE

            <OFX><CREDITCARDMSGSRSV1><CCSTMTTRNRS><CCSTMTRS>
            <CURDEF>GBP
            <CCACCTFROM><ACCTID>1234</CCACCTFROM>
            <BANKTRANLIST>${transactions.joinToString("\n")}</BANKTRANLIST>
            </CCSTMTRS></CCSTMTTRNRS></CREDITCARDMSGSRSV1></OFX>
            """.trimIndent()
        return readFile(SourceFile("statement.ofx", content.encodeToByteArray()), NOW)
    }

    private fun transaction(
        id: String,
        amount: String,
        name: String,
        memo: String,
    ) = "<STMTTRN><TRNTYPE>DEBIT<DTPOSTED>20250101000000<TRNAMT>$amount<FITID>$id<NAME>$name<MEMO>$memo</STMTTRN>"

    private fun ImportRecord.ownAmount() = lines.single { it.standing == Standing.Own }.amount.toString()

    private companion object {
        val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
