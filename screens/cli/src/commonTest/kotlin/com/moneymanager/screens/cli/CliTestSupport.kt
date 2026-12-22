package com.moneymanager.screens.cli

import com.github.ajalt.clikt.core.context
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.Terminal
import com.github.ajalt.mordant.terminal.TerminalRecorder
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

internal class MmRun(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

/** `mm` with settings in memory and no log file, so that a test touches nothing of the person's. */
internal class TestCli(
    val settings: InMemoryLocalSettings = InMemoryLocalSettings(),
) {
    private val platform = CliPlatform(fileLedgerStore(), { settings }, { null }, version = "9.9.9")

    suspend fun run(
        vararg argv: String,
        interactive: Boolean = false,
        input: List<String> = emptyList(),
    ): MmRun {
        val recorder =
            TerminalRecorder(ansiLevel = AnsiLevel.NONE, width = 200, outputInteractive = interactive, inputInteractive = interactive)
        recorder.inputLines = input.toMutableList()
        val command = MmCommand(platform)
        command.context { terminal = Terminal(terminalInterface = recorder) }
        val code = command.execute(argv.asList())
        return MmRun(code, recorder.stdout(), recorder.stderr())
    }
}

/** A folder of its own, so that nothing else is found beside a database in it. */
internal class TestFolder {
    private val folder = Path(SystemTemporaryDirectory, "mm2-cli-${Random.nextLong().toULong()}")

    init {
        SystemFileSystem.createDirectories(folder)
    }

    fun file(name: String): Path = Path(folder, name)

    fun delete() {
        SystemFileSystem.list(folder).forEach { SystemFileSystem.delete(it) }
        SystemFileSystem.delete(folder)
    }
}
