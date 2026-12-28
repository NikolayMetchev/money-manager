package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class PrecisionLedgerTest {
    @Test
    fun `a file with one amount of more than 18 decimals still imports its other rows`() =
        runTest {
            withInMemoryLedger { database ->
                val now = Instant.parse("2026-06-01T00:00:00Z")
                val strategy =
                    csvStrategy(
                        listOf("Date", "Amount"),
                        """[{ "then": { "time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] }, $PAYMENT } }]""",
                    )
                val csv =
                    """
                    Date,Amount
                    2026-01-02,-5
                    2026-01-03,-9.1234567890123456789
                    2026-01-04,-7
                    """.trimIndent()
                val read = assertIs<FileReading.Read>(readFile(SourceFile("a.csv", csv.encodeToByteArray()), now, listOf(strategy)))
                val report = database.applyRequest(ImportRequest(listOf(read.file), now.onTestDevice()))
                assertEquals(RequestStatus.SAVED, report.status, report.problems.toString())
                assertEquals(1, report.sources.single().unreadRows)
                assertEquals(
                    listOf("-5", "-7"),
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .filter { it.account == "Bank" }
                        .map { it.amount }
                        .sorted(),
                )
                assertEquals(emptyList(), database.integrityProblems())
            }
        }
}
