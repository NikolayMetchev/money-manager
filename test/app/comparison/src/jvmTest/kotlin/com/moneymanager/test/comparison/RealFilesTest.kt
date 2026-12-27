package com.moneymanager.test.comparison

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The report on real files, with made-up files and a made-up old database in place of real ones. */
class RealFilesTest {
    @Test
    fun the_old_database_is_read() {
        val directory = createTempDirectory("comparison-test")
        val database = directory.resolve("old.db")
        writeOldDatabase(database, "a checksum")

        val old = readOldDatabase(database)

        assertEquals(
            listOf(Triple("paypal.csv", "PayPal", "PayPal CSV")),
            old.files.map { Triple(it.name, it.account, it.strategy) },
        )
        assertEquals(mapOf("Bank" to "1234"), old.cards)
        assertEquals(mapOf("Bank" to listOf("(?i:MY BANK)")), old.accountPatterns)
        assertEquals(listOf("GBP" to emptyList(), "BTC" to listOf("XBT")), old.assets.map { it.code to it.aliases })
        assertEquals(listOf("PayPal API" to listOf(ANSWER_URL to ANSWER)), old.downloads.map { it.name to it.answers })
        assertEquals(
            mapOf(
                Holding("PayPal", "GBP") to "7.5",
                Holding("PayPal", "BTC") to "1.5",
                Holding("Bank", "GBP") to "-15",
            ),
            old.balances.holdings.associateWith { old.balances[it].plain() },
        )
    }

    @Test
    fun it_says_which_files_are_missing_and_what_the_database_kept(): Unit =
        report(files = listOf("new.csv", "notes.txt"), newApp = { null }, unread = { emptyList() }) { lines ->
            assertEquals(
                listOf(
                    "Files: 0 in both, 1 only in the folder, 1 only in the database",
                    "  only in the folder: new.csv",
                    "  only in the database: paypal.csv",
                    "Downloads: 1",
                    "  PayPal API: 1, with 1 answers",
                    "Balances: 3 in the old app",
                    "v2 can't read all of this yet",
                ),
                lines,
            )
        }

    @Test
    fun v2_gets_the_files_that_were_imported_and_the_downloads() {
        var gift: Gift? = null
        report(
            files = listOf("paypal.csv", "new.csv"),
            newApp = {
                gift = it
                null
            },
            unread = { emptyList() },
        ) {
            val [file, download] = requireNotNull(gift).sources
            assertEquals("paypal.csv", file.name)
            assertEquals(listOf(ANSWER_URL to ANSWER), (download as Given.Download).answers)
        }
    }

    @Test
    fun balances_that_differ_are_listed(): Unit =
        report(files = listOf("paypal.csv"), newApp = { Balances(listOf(Holding("PayPal", "GBP") to BigDecimal("7.5"))) }) { lines ->
            assertEquals(
                listOf("2 balances differ in v2, which has 1", "  Bank, GBP: was -15, is 0", "  PayPal, BTC: was 1.5, is 0"),
                lines.takeLast(3),
            )
        }

    @Test
    fun naming_a_strategy_and_an_account_gives_v2_only_its_files_and_compares_only_that_account() {
        var gift: Gift? = null
        report(
            files = listOf("paypal.csv"),
            newApp = {
                gift = it
                Balances(emptyList())
            },
            only = Only(setOf("PayPal CSV"), setOf("PayPal")),
        ) { lines ->
            assertEquals(listOf("paypal.csv"), requireNotNull(gift).sources.map { it.name })
            assertEquals(
                listOf("Downloads: 0", "Balances: 2 in the old app", "2 balances differ in v2, which has 0"),
                lines.drop(1).take(3),
            )
        }
    }

    @Test
    fun an_explicit_partial_comparison_reports_each_omitted_file(): Unit =
        report(
            files = listOf("paypal.csv"),
            newApp = { error("The partial comparison uses the readable sources") },
            only = Only(setOf("PayPal CSV"), setOf("PayPal")),
            compareReadable = true,
        ) { lines ->
            assertTrue("Partial comparison: 1 unread files omitted" in lines)
            assertTrue(lines.any { it.startsWith("  paypal.csv: ") })
            assertTrue(lines.any { "balances differ in v2, which has 0" in it })
        }

    @Test
    fun the_old_database_can_also_be_given_as_a_comparison_file() {
        var gift: Gift? = null
        report(
            files = listOf("paypal.csv"),
            newApp = {
                gift = it
                Balances(emptyList())
            },
            includeOldLedger = true,
        ) { lines ->
            val files = checkNotNull(gift).sources.filterIsInstance<Given.File>()
            assertEquals(2, files.size)
            assertTrue(
                files.any {
                    it.content
                        .take(16)
                        .toByteArray()
                        .decodeToString() == "SQLite format 3\u0000"
                },
            )
            assertTrue("The old database is included as Money Manager comparison evidence" in lines)
        }
    }

    @Test
    fun an_explicit_previous_bank_choice_identifies_a_generic_qif_receipt() =
        runTest {
            val file =
                Given.File(
                    "statement.qif",
                    """
                    !Type:CCard
                    D01/01/2026
                    T10.00
                    PPAYMENT RECEIVED - THANK YOU
                    ^
                    """.trimIndent().encodeToByteArray(),
                    "Example Card",
                    chosenStrategy = "Santander QIF",
                )
            val batch = checkNotNull(Gift(listOf(file)).readFiles()).single().batch
            assertEquals("Santander QIF", batch.reading.strategy)
            assertEquals(1, batch.records.size)
        }

    @Test
    fun a_database_that_is_not_there_is_not_made() {
        val missing = createTempDirectory("comparison-test").resolve("typo.db")
        assertFailsWith<IllegalArgumentException> { readOldDatabase(missing) }
        assertFalse(missing.exists())
    }

    /** The report on a folder with [files] and an old database, which it must not change. */
    private fun report(
        files: List<String>,
        newApp: NewApp,
        only: Only = Only(),
        unread: suspend (Gift) -> List<String> = { it.unreadFiles() + it.unreadDownloads() },
        includeOldLedger: Boolean = false,
        compareReadable: Boolean = false,
        check: (List<String>) -> Unit,
    ): Unit =
        runTest {
            val directory = createTempDirectory("comparison-test")
            val folder = createTempDirectory(directory, "folder")
            files.forEach { folder.resolve(it).writeText(it) }
            // The statement's content is its name, so this is the checksum the old app would have kept for it.
            val statement: Path = directory.resolve("paypal.csv").also { it.writeText("paypal.csv") }
            val database = directory.resolve("old.db")
            writeOldDatabase(database, oldChecksum(statement))
            val before = database.readBytes()
            val lines =
                realFilesReport(
                    folder,
                    database,
                    newApp,
                    only = only,
                    unread = unread,
                    includeOldLedger = includeOldLedger,
                    compareReadable = compareReadable,
                )
            assertContentEquals(before, database.readBytes())
            check(lines)
        }
}
