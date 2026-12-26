package com.moneymanager.screens.cli

import com.moneymanager.files.writeText
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

private const val STRATEGY =
    """
    {"name":"Statements","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{
      "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
      "description":"Paid",
      "lines":{"own":{"is":"own","account":{"name":"Current"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
               "other":{"is":"claimed","account":{"name":"Shop"}}}
    }}]}
    """

class TryStrategyCommandTest {
    @Test
    fun showsEachRecordWithTheNumberOfTheRuleThatGaveEachPart() =
        runTest {
            val folder = TestFolder()
            try {
                writeText(folder.file("statement.csv"), listOf("Date,Amount", "2026-05-01,-5", "soon,-1").joinToString("\n"))
                writeText(folder.file("strategy.json"), STRATEGY)

                val tried =
                    TestCli()
                        .run(
                            "try-strategy",
                            folder.file("statement.csv").toString(),
                            "--strategy-file",
                            folder.file("strategy.json").toString(),
                        ).data<TriedJson>()

                assertEquals(true, tried.fits)
                val record = tried.records.single()
                assertEquals(listOf("2"), record.rows)
                assertEquals("Paid", record.description)
                assertEquals(setOf(1), record.rules.values.toSet())
                assertEquals(listOf("3" to "unreadable"), tried.otherRows.map { it.row to it.result })
            } finally {
                folder.delete()
            }
        }

    @Test
    fun wantsExactlyOneStrategy() =
        runTest {
            val run = TestCli().run("try-strategy", "statement.csv")

            assertEquals(ExitCodes.USAGE, run.exitCode)
            assertContains(run.stderr, "--strategy NAME or --strategy-file PATH")
        }
}
