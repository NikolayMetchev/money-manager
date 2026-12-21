package com.moneymanager.test.comparison

import com.moneymanager.domain.model.DbLocation
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.reimportoracle.OracleCorpus
import com.moneymanager.test.reimportoracle.OracleDatabase
import com.moneymanager.test.reimportoracle.OracleScenario
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The report on real files, with the files of a scenario in place of real ones. */
class RealFilesTest {
    private val scenario = OracleCorpus.PAYPAL_CSV_API
    private val csv =
        scenario.sources
            .first()
            .file.fileName

    @Test
    fun it_says_which_files_are_missing_and_what_the_database_kept(): Unit =
        report(files = listOf("new.csv", "notes.txt"), newApp = { null }) { [lines, old] ->
            assertEquals(
                listOf(
                    "Files: 0 in both, 1 only in the folder, 1 only in the database",
                    "  only in the folder: new.csv",
                    "  only in the database: $csv",
                    "Downloads: 1",
                    "  PayPal API: 1, with ${scenario.download().answers.size} answers",
                    "Balances: ${old.holdings.size} in the old app",
                    "v2 can't read all of this yet",
                ),
                lines,
            )
        }

    @Test
    fun v2_gets_the_files_that_were_imported_and_the_downloads() {
        var gift: Gift? = null
        report(
            files = listOf(csv, "new.csv"),
            newApp = {
                gift = it
                null
            },
        ) {
            val [file, download] = requireNotNull(gift).sources
            assertEquals(csv, file.name)
            assertEquals(scenario.download().answers, (download as Given.Download).answers)
        }
    }

    @Test
    fun balances_that_differ_are_listed(): Unit =
        report(files = listOf(csv), newApp = { Balances(emptyList()) }) { [lines, old] ->
            assertEquals(
                listOf("${old.holdings.size} balances differ in v2, which has 0") +
                    old.holdings.sortedBy { it.toString() }.map { "  $it: was ${old[it].plain()}, is 0" },
                lines.takeLast(old.holdings.size + 1),
            )
        }

    @Test
    fun naming_a_strategy_and_an_account_gives_v2_only_its_files_and_compares_only_that_account() {
        var gift: Gift? = null
        report(
            files = listOf(csv),
            newApp = {
                gift = it
                Balances(emptyList())
            },
            only = Only(setOf(PAYPAL_CSV), setOf(PAYPAL)),
        ) { [lines, old] ->
            assertEquals(listOf(csv), requireNotNull(gift).sources.map { it.name })
            val paypal = old.holdings.filter { it.account == PAYPAL }
            assertTrue(paypal.isNotEmpty())
            assertTrue(paypal.size < old.holdings.size)
            assertEquals(
                listOf("Downloads: 0", "Balances: ${paypal.size} in the old app", "${paypal.size} balances differ in v2, which has 0"),
                lines.drop(1).take(3),
            )
        }
    }

    @Test
    fun an_explicit_partial_comparison_reports_each_omitted_file(): Unit =
        report(
            files = listOf(csv),
            newApp = { error("The partial comparison uses the readable sources") },
            only = Only(setOf(PAYPAL_CSV), setOf(PAYPAL)),
            compareReadable = true,
        ) { [lines, _] ->
            assertTrue("Partial comparison: 1 unread files omitted" in lines)
            assertTrue(lines.any { it.startsWith("  $csv: ") })
            assertTrue(lines.any { "balances differ in v2, which has 0" in it })
        }

    @Test
    fun the_old_database_can_also_be_given_as_a_comparison_file() {
        var gift: Gift? = null
        report(
            files = listOf(csv),
            newApp = {
                gift = it
                Balances(emptyList())
            },
            includeOldLedger = true,
        ) { [lines, _] ->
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
            assertTrue(lines.any { it == "The old database is included as Money Manager comparison evidence" })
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
    fun a_database_that_is_not_there_is_not_made() =
        runTest {
            val missing = createTempDirectory("comparison-test").resolve("typo.db")
            assertFailsWith<IllegalArgumentException> { readOldDatabase(missing) }
            assertFalse(missing.exists())
        }

    /** The report on a folder with [files] and a database that the old app imported [scenario] into, which it must not change. */
    private fun report(
        files: List<String>,
        newApp: NewApp,
        only: Only = Only(),
        includeOldLedger: Boolean = false,
        compareReadable: Boolean = false,
        check: (Pair<List<String>, Balances>) -> Unit,
    ): Unit =
        runTest(timeout = 10.minutes) {
            val folder = createTempDirectory("comparison-test")
            files.forEach { folder.resolve(it).writeText(it) }
            val location: DbLocation = createTestDatabaseLocation()
            OracleDatabase.with(scenario, location) {
                import()
                val old = db.balances()
                val database = Path(location.path)
                val before = database.readBytes()
                // The oracle gives its files a made-up checksum.
                val lines =
                    realFilesReport(
                        folder,
                        database,
                        newApp,
                        { file: Path -> "checksum-${file.name}" },
                        only,
                        includeOldLedger = includeOldLedger,
                        compareReadable = compareReadable,
                    )
                assertContentEquals(before, database.readBytes())
                check(lines to old)
            }
        }

    private companion object {
        const val PAYPAL = "PayPal"
        const val PAYPAL_CSV = "PayPal CSV"
    }

    private fun OracleScenario.download() = gift().sources.filterIsInstance<Given.Download>().single()
}
