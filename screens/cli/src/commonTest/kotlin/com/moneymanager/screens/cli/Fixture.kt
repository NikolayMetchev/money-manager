package com.moneymanager.screens.cli

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

internal class Fixture(
    val cli: TestCli,
    val location: String,
) {
    suspend fun mm(
        vararg argv: String,
        interactive: Boolean = false,
        input: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
    ): MmRun = cli.run("--db", location, *argv, interactive = interactive, input = input, env = env)

    suspend fun json(vararg argv: String): String {
        val run = mm(*argv)
        assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
        return run.stdout.trim()
    }
}

/** Runs [block] against a new database that [seed] filled. */
internal fun withFixture(
    installStrategies: Boolean = false,
    seed: suspend (MoneyManagerDatabase) -> Unit = { seedQueryFixture(it, installStrategies) },
    block: suspend Fixture.() -> Unit,
): TestResult =
    runTest(timeout = 2.minutes) {
        val folder = TestFolder()
        try {
            val ledger = fileLedgerStore().open(folder.file("test.db").toString())
            ledger.use { seed(it.database) }
            Fixture(TestCli(), ledger.location).block()
        } finally {
            folder.delete()
        }
    }
