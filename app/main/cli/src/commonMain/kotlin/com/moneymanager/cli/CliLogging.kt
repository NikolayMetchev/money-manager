package com.moneymanager.cli

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import com.moneymanager.database.LEDGER_SQL_LOG_TAG
import com.moneymanager.files.appDataDirectory
import com.moneymanager.files.appendText
import com.moneymanager.terminal.StderrRegion
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.time.Clock

/** Version 1 of `mm` logs beside it, to `mm.log`. */
internal fun defaultLogFile(): Path = Path(Path(appDataDirectory(), "logs"), "mm2.log")

/**
 * Routes Kermit for a run. Logs never touch stdout, which carries the command's result: errors (or everything with
 * [verbose]) go to stderr, unless [quiet]. Info and above go to [logFile] or its SQL companion file.
 */
internal fun installCliLogging(
    stderr: StderrRegion,
    verbose: Boolean,
    quiet: Boolean,
    logFile: Path?,
) {
    val stderrSeverity = if (verbose) Severity.Debug else Severity.Error
    val writers =
        buildList {
            if (!quiet) add(StderrLogWriter(stderr, stderrSeverity))
            logFile?.let {
                add(FileLogWriter(it, sqlOnly = false))
                val sqlFile = Path(it.parent ?: Path("."), "${it.name.substringBeforeLast('.')}-sql.log")
                add(FileLogWriter(sqlFile, sqlOnly = true))
            }
        }
    Logger.setLogWriters(writers)
    Logger.setMinSeverity(if (logFile != null) minOf(stderrSeverity, Severity.Info) else stderrSeverity)
}

// Through the region, so a log line during live progress is printed above the bars rather than torn by them.
private class StderrLogWriter(
    private val stderr: StderrRegion,
    private val minSeverity: Severity,
) : LogWriter() {
    override fun isLoggable(
        tag: String,
        severity: Severity,
    ): Boolean = severity >= minSeverity

    override fun log(
        severity: Severity,
        message: String,
        tag: String,
        throwable: Throwable?,
    ) {
        val cause = throwable?.let { ": $it" }.orEmpty()
        stderr.printAbove("${severity.name.lowercase()}: $message$cause\n")
    }
}

/** Appends to [file], rolling it over to `<name>.1` once it passes [MAX_LOG_BYTES] at startup. */
private class FileLogWriter(
    private val file: Path,
    private val sqlOnly: Boolean,
) : LogWriter() {
    init {
        val _ =
            runCatching {
                val size = SystemFileSystem.metadataOrNull(file)?.size ?: 0
                if (size > MAX_LOG_BYTES) SystemFileSystem.atomicMove(file, Path(file.parent ?: Path("."), "${file.name}.1"))
            }
    }

    override fun isLoggable(
        tag: String,
        severity: Severity,
    ): Boolean = severity >= Severity.Info && (tag == LEDGER_SQL_LOG_TAG) == sqlOnly

    override fun log(
        severity: Severity,
        message: String,
        tag: String,
        throwable: Throwable?,
    ) {
        val line =
            buildString {
                append(Clock.System.now())
                    .append(' ')
                    .append(severity.name)
                    .append(" [")
                    .append(tag)
                    .append("] ")
                append(message).append('\n')
                throwable?.let { append(it.stackTraceToString()).append('\n') }
            }
        // A log line must never fail the command (read-only home, full disk).
        val _ = runCatching { appendText(file, line) }
    }
}

private const val MAX_LOG_BYTES = 10L * 1024 * 1024
