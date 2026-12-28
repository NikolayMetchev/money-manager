package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class BarclaycardLedgerTest {
    @Test
    fun `a foreign purchase with an included fee writes all three legs`() =
        runTest {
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
                <BANKTRANLIST>
                <STMTTRN><TRNTYPE>DEBIT<DTPOSTED>20250101000000<TRNAMT>-12<FITID>20250101000000001
                <NAME>EXAMPLE SHOP<MEMO>1234/15.00 U.S. DOLLAR USA Transaction Fee £0.50</STMTTRN>
                </BANKTRANLIST>
                </CCSTMTRS></CCSTMTTRNRS></CREDITCARDMSGSRSV1></OFX>
                """.trimIndent()
            val time = Instant.parse("2026-01-01T00:00:00Z")
            val reading = assertIs<FileReading.Read>(readFile(SourceFile("statement.ofx", content.encodeToByteArray()), time))
            withInMemoryLedger { database ->
                database.applyRequest(ImportRequest(listOf(reading.file), time.onTestDevice())).requireSaved()
                val legs =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                assertEquals(
                    mapOf("Barclaycard" to "-12", "EXAMPLE SHOP" to "15", "Barclaycard Fees" to "0.5"),
                    legs.associate { it.account to it.amount },
                )
            }
        }
}
