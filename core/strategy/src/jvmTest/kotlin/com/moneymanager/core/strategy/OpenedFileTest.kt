package com.moneymanager.core.strategy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

class OpenedFileTest {
    private val file = SourceFile("example.csv", CSV.encodeToByteArray())

    private fun strategy(vararg columns: String) =
        csvStrategy(
            columns.toList(),
            """[{ "then": { "time": { "read": "2026-06-30", "formats": ["iso"] }, "description": "{Name}", $PAYMENT } }]""",
        )

    @Test
    fun `a file is read once however often a draft of the strategy is tried`() =
        runTest {
            val opened = OpenedFile(file)
            val first = opened.sample(strategy("Type", "Amount", "Name"))
            val table = opened.sheets()

            val second = opened.sample(strategy("Type", "Amount", "Name"))

            assertSame(table, opened.sheets())
            assertTrue(first.fits)
            assertEquals(2, second.output.records.size)
            assertEquals(listOf("Type", "Amount", "Name"), second.sheets.single().columns)
            assertEquals(
                2,
                second.output.trace
                    ?.rows
                    ?.size,
            )
        }

    @Test
    fun `a draft that does not fit the file is still read`() =
        runTest {
            val sample = OpenedFile(file).sample(strategy("Type", "Amount", "Name", "Balance"))

            assertFalse(sample.fits)
            assertEquals(2, sample.output.records.size)
        }

    @Test
    fun `a reading can be stopped`() =
        runTest {
            var rows = 0
            val reading =
                async {
                    val job = currentCoroutineContext().job
                    OpenedFile(file).sample(strategy("Type", "Amount", "Name")) {
                        rows++
                        job.cancel()
                    }
                }

            assertFailsWith<CancellationException> { reading.await() }
            assertEquals(1, rows)
        }

    @Test
    fun `kept responses written as a file read back the same`() {
        val exchange =
            Exchange(
                "accounts",
                "GET",
                "https://bank.example/accounts",
                emptyMap(),
                Instant.parse("2026-06-01T00:00:00Z"),
                """[{ "id": "1" }]""",
                Instant.parse("2026-06-01T00:00:01Z"),
            )

        val read = DownloadFile.read(DownloadFile.write(listOf(exchange))).single()

        assertEquals(exchange.url, read.url)
        assertEquals(exchange.body, read.body)
        assertEquals(exchange.requestedAt, read.requestedAt)
        assertFailsWith<IllegalArgumentException> { DownloadFile.read("nonsense") }
    }
}

private const val CSV =
    """
    Type,Amount,Name
    PAYMENT,-5.00,Shop
    PAYMENT,-6.00,Cafe
    """.trimIndent()
