package com.moneymanager.screens.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.moneymanager.core.db.withFileLedger
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.importFiles
import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.core.strategy.CsvFile
import com.moneymanager.core.strategy.readCsvFile
import com.moneymanager.files.lastModifiedEpochMs
import com.moneymanager.files.readBytes
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.screens.frame.AppFrame
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlin.time.Clock
import kotlin.time.Instant

/** CSV imports can be supplied at startup while the Sources page is being built. */
fun main(args: Array<String>) {
    val file = defaultDatabaseFile()
    runBlocking {
        val files =
            args
                .drop(1)
                .map { name ->
                    val path = Path(name)
                    val csv = CsvFile(path.name, readBytes(path), args.first())
                    requireNotNull(readCsvFile(csv, Instant.fromEpochMilliseconds(lastModifiedEpochMs(path)))) {
                        "Unsupported CSV: $name"
                    }
                }.distinctBy { it.batch.source }
        withFileLedger(file) { database ->
            database.importFiles(ImportRequest(files, Clock.System.now()))
            val pages = LedgerPages(database)
            application(exitProcessOnExit = false) {
                Window(
                    onCloseRequest = ::exitApplication,
                    title = "Money Manager 2: ${file.name}",
                    state = rememberWindowState(width = 1000.dp, height = 700.dp),
                ) {
                    AppFrame(pages)
                }
            }
        }
    }
}
