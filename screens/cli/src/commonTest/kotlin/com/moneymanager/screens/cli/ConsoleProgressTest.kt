package com.moneymanager.screens.cli

import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.Terminal
import com.github.ajalt.mordant.terminal.TerminalRecorder
import com.moneymanager.terminal.StderrRegion
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ESC = '\u001b'

class ConsoleProgressTest {
    private val recorder =
        TerminalRecorder(ansiLevel = AnsiLevel.NONE, width = 80, inputInteractive = true).also {
            it.inputLines = mutableListOf("Alice")
        }
    private val terminal = Terminal(terminalInterface = recorder)
    private val region = StderrRegion { terminal.rawPrint(it, stderr = true) }
    private val console = Console(terminal, { null }, vaultPasswordFromStdin = false, quiet = false, stderr = region)

    @Test
    fun aMessageDuringLiveProgressIsPrintedAboveTheBars() {
        region.draw("bar")

        console.warn("Downloads are slow")

        val expected =
            """
            |$ESC[?25lbar
            |$ESC[1F$ESC[JDownloads are slow
            |bar
            |
            """.trimMargin()
        assertEquals(expected, recorder.stderr())
    }

    @Test
    fun aPromptClearsTheBarsUntilItIsAnswered() =
        runTest {
            region.draw("bar")

            val answer = console.text("Name", default = "Bob")

            val expected =
                """
                |$ESC[?25lbar
                |$ESC[1F$ESC[J$ESC[?25hName [Bob]: $ESC[?25lbar
                |
                """.trimMargin()
            assertEquals("Alice", answer)
            assertEquals(expected, recorder.stderr())
        }
}
