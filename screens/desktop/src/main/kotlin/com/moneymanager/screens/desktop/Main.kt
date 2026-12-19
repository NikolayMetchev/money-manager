package com.moneymanager.screens.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.moneymanager.core.db.LedgerOpenException
import com.moneymanager.core.db.withFileLedger
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import com.moneymanager.files.lastModifiedEpochMs
import com.moneymanager.files.readBytes
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.screens.frame.AppFrame
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import java.awt.GraphicsEnvironment
import javax.swing.JOptionPane
import kotlin.time.Clock
import kotlin.time.Instant

/** CSV imports can be supplied at startup while the Sources page is being built. */
fun main(args: Array<String>) {
    val file = defaultDatabaseFile()
    try {
        runBlocking {
            val files =
                args
                    .drop(1)
                    .map { name ->
                        val path = Path(name)
                        val account = AccountRecord(listOf(Fact(args.first())), emptyList())
                        val source = SourceFile(path.name, readBytes(path), account)
                        when (val reading = readFile(source, Instant.fromEpochMilliseconds(lastModifiedEpochMs(path)))) {
                            is FileReading.Read -> reading.file
                            FileReading.NotRecognised -> error("No strategy reads $name")
                            is FileReading.CannotRead -> error(reading.reason)
                            is FileReading.Several -> error("$name fits ${reading.strategies.joinToString()}")
                        }
                    }.distinctBy { it.batch.source }
            withFileLedger(file) { database ->
                database.applyRequest(ImportRequest(files, Clock.System.now())).requireSaved()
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
    } catch (failure: LedgerOpenException) {
        val message = checkNotNull(failure.message)
        System.err.println(message)
        if (!GraphicsEnvironment.isHeadless()) {
            JOptionPane.showMessageDialog(null, message, "Money Manager 2", JOptionPane.INFORMATION_MESSAGE)
        }
    }
}
