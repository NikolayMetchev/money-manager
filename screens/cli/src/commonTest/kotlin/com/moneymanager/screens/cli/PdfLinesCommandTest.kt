package com.moneymanager.screens.cli

import com.moneymanager.files.writeAtomically
import com.moneymanager.pdf.testing.STATEMENT_EXCERPT_PDF
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class PdfLinesCommandTest {
    @Test
    fun aMissingFileIsAUsageError() =
        runTest {
            val run = TestCli().run("pdf-lines", "no-such-statement.pdf")

            assertEquals(ExitCodes.USAGE, run.exitCode)
            assertContains(run.stderr, "No such file: no-such-statement.pdf")
        }

    @Test
    fun printsAPdfsLinesInReadingOrder() =
        runTest {
            val folder = TestFolder()
            try {
                val file = folder.file("statement.pdf")
                writeAtomically(file, STATEMENT_EXCERPT_PDF)

                val lines = TestCli().run("pdf-lines", file.toString()).data<List<PdfLineJson>>()

                assertEquals(listOf(1, 2, 3), lines.map { it.line })
                assertEquals("Statement Date 19/01/13", lines.first().text)
                assertEquals("parsed", lines.first().method)
                assertContains(TestCli().run("pdf-lines", file.toString(), interactive = true).stdout, "Statement Date")
            } finally {
                folder.delete()
            }
        }
}
