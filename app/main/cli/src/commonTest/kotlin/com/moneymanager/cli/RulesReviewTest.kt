package com.moneymanager.cli

import com.moneymanager.database.writer.write
import com.moneymanager.importer.MATCHING_RULES
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.testLedgers
import com.moneymanager.test.di.seedRulesReview
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class RulesReviewTest {
    @Test
    fun anImportExplainsHowToAcceptUpdatedRulesOrOpenANewerDatabase() =
        runTest {
            val ledgers = testLedgers()
            val cli = TestCli(store = ledgers.store)
            try {
                ledgers.store.open(ledgers.location).use { it.database.seedRulesReview() }
                val needsReview = cli.run("--db", ledgers.location, "import", "all")
                assertEquals(ExitCodes.NEEDS_ATTENTION, needsReview.exitCode)
                assertEquals("", needsReview.stdout)
                assertContains(needsReview.stderr, "Run `mm tui` with this database and accept the report.")

                ledgers.store.open(ledgers.location).use { ledger ->
                    val database = ledger.database
                    database.write.decisionsQueries.saveChangeRules(
                        database.insertTestChange("2026-12-30T00:00:00Z"),
                        (MATCHING_RULES + 1).toLong(),
                    )
                }
                val needsUpdate = cli.run("--db", ledgers.location, "import", "all")
                assertEquals(ExitCodes.NEEDS_ATTENTION, needsUpdate.exitCode)
                assertContains(needsUpdate.stderr, "Update Money Manager")
            } finally {
                ledgers.delete()
            }
        }
}
