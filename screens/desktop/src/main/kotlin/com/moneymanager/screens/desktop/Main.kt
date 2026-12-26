package com.moneymanager.screens.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.moneymanager.computername.computersName
import com.moneymanager.core.db.FileLedgerStore
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.LedgerOpenException
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.core.model.Fact
import com.moneymanager.core.session.Databases
import com.moneymanager.core.session.Startup
import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import com.moneymanager.files.lastModifiedEpochMs
import com.moneymanager.files.readBytes
import com.moneymanager.localsettings.desktopLocalSettings
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.frame.APPEARANCE
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.frame.LAST_PLACE
import com.moneymanager.pages.frame.OWNER_FILTER
import com.moneymanager.pages.frame.deviceName
import com.moneymanager.pages.frame.installation
import com.moneymanager.pages.history.ChangePages
import com.moneymanager.pages.history.HISTORY_FILTER
import com.moneymanager.pages.history.HistoryPages
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.pages.pay.PayPages
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.spending.SpendingPages
import com.moneymanager.pages.strategy.EditorPages
import com.moneymanager.pages.todo.ToDoPages
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.accounts.AccountsScreens
import com.moneymanager.screens.checks.ChecksScreens
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.frame.ErrorScreen
import com.moneymanager.screens.history.HistoryScreens
import com.moneymanager.screens.pay.PayScreens
import com.moneymanager.screens.setup.SetupScreens
import com.moneymanager.screens.spending.SpendingScreens
import com.moneymanager.screens.strategy.StrategyScreens
import com.moneymanager.screens.todo.ToDoScreens
import com.moneymanager.screens.transactions.TransactionScreens
import com.moneymanager.screens.why.WhyScreens
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlinx.io.files.Path
import java.awt.GraphicsEnvironment
import javax.swing.JOptionPane
import kotlin.time.Clock
import kotlin.time.Instant

private const val TITLE = "Money Manager 2"

/**
 * CSV files can be supplied at startup, with their account first. `--db <file>` before them opens, or
 * creates, that database rather than the one opened last.
 */
fun main(args: Array<String>) {
    val named = args.getOrNull(1).takeIf { args.firstOrNull() == "--db" }
    val imports = if (named == null) args.toList() else args.drop(2)
    try {
        runBlocking {
            val files =
                imports
                    .drop(1)
                    .map { name ->
                        val path = Path(name)
                        val account = AccountRecord(listOf(Fact(imports.first())), emptyList())
                        val source = SourceFile(path.name, readBytes(path), account)
                        when (val reading = readFile(source, Instant.fromEpochMilliseconds(lastModifiedEpochMs(path)))) {
                            is FileReading.Read -> reading.file
                            FileReading.NotRecognised -> error("No strategy reads $name")
                            is FileReading.CannotRead -> error(reading.reason)
                            is FileReading.Several -> error("$name fits ${reading.strategies.joinToString()}")
                        }
                    }.distinctBy { it.batch.source }
            val databases = Databases(FileLedgerStore(), desktopLocalSettings)
            val ledger = openAtStart(databases, named) ?: return@runBlocking
            try {
                val memory = DeviceMemory(desktopLocalSettings)
                if (files.isNotEmpty()) {
                    val stamp = ChangeStamp(Clock.System.now(), Device(memory.installation(), memory.deviceName(computersName())))
                    ledger.database.applyRequest(ImportRequest(files, stamp)).requireSaved()
                }
                val pages = LedgerPages(ledger.database)
                val device = { Device(memory.installation(), memory.deviceName(computersName())) }
                val stamp = { ChangeStamp(Clock.System.now(), device()) }
                val accounts =
                    AccountsPages(ledger.database, { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }, stamp)
                val why = WhyPages(ledger.database, stamp)
                val checks = ChecksScreens(ChecksPages(ledger.database, stamp))
                val pay = PayPages(ledger.database, { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }, stamp)
                val toDo =
                    ToDoScreens(ToDoPages(ledger.database, { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }, stamp))
                val transactions = TransactionScreens(TransactionPages(ledger.database, stamp, this))
                val spendingPages =
                    SpendingPages(ledger.database, { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }, stamp, this)
                val spending = SpendingScreens(spendingPages, memory.database(ledger.location))
                var appearance by mutableStateOf(memory.device[APPEARANCE])
                val setup =
                    SetupScreens(SetupPages(ledger.database, stamp, memory, computersName()) { appearance = it })
                val changes = ledger.marks()
                val tasks = TaskManager(this)
                val sources = sourceScreens(ledger, device, tasks)
                val historyMemory = memory.database(ledger.location)
                val history =
                    HistoryScreens(
                        HistoryPages(ledger.database),
                        ChangePages(ledger.database, stamp),
                        this,
                        historyMemory[HISTORY_FILTER],
                    ) { historyMemory[HISTORY_FILTER] = it }
                val strategies = StrategyScreens(EditorPages(ledger.database), this)
                val opensWith = memory.device[LAST_PLACE]
                application(exitProcessOnExit = false) {
                    Window(
                        onCloseRequest = ::exitApplication,
                        title = "$TITLE: ${Path(ledger.location).name}",
                        state = rememberWindowState(width = 1000.dp, height = 700.dp),
                    ) {
                        val databaseMemory = memory.database(ledger.location)
                        AppFrame(
                            listOf(
                                transactions,
                                WhyScreens(why, toDo.extras(transactions)),
                                AccountsScreens(accounts),
                                checks,
                                PayScreens(pay),
                                strategies,
                                spending,
                                sources,
                                toDo,
                                history,
                                setup,
                            ),
                            opensWith,
                            appearance,
                            people = pages::people,
                            rememberedPeople = databaseMemory[OWNER_FILTER],
                            onPeople = { databaseMemory[OWNER_FILTER] = it },
                            changes = changes,
                            tasks = tasks,
                        ) { memory.device[LAST_PLACE] = it }
                    }
                }
            } finally {
                databases.close()
            }
        }
    } catch (failure: LedgerOpenException) {
        couldNotStart(checkNotNull(failure.message))
    } catch (expected: Exception) {
        couldNotStart(expected.message ?: "Something went wrong.", expected.stackTraceToString())
    }
}

/** Says why the app can't start, instead of only printing it: a person who started it from an icon sees no output. */
private fun couldNotStart(
    message: String,
    details: String? = null,
) {
    System.err.println(details ?: message)
    if (GraphicsEnvironment.isHeadless()) return
    application(exitProcessOnExit = false) {
        Window(onCloseRequest = ::exitApplication, title = TITLE) { ErrorScreen(message, details) }
    }
}

/**
 * Until Set-up has its Databases page (U22b), the choice a person has to make here is only whether to carry on with the
 * default database. Null when they don't.
 */
private suspend fun openAtStart(
    databases: Databases,
    named: String?,
): Ledger? =
    when (val startup = databases.startup(named)) {
        is Startup.Open -> {
            databases.open(startup.location)
        }

        is Startup.Create -> {
            databases.create(startup.location)
        }

        is Startup.Choose -> {
            val gone = startup.gone
            if (gone == null || confirmDefault(gone)) databases.openOrCreate(defaultDatabaseFile().toString()) else null
        }
    }

private suspend fun Databases.openOrCreate(location: String): Ledger =
    if (startup(location) is Startup.Create) create(location) else open(location)

private fun confirmDefault(gone: String): Boolean {
    val message = "The database $gone is no longer there.\nOpen the default database, ${defaultDatabaseFile()}, instead?"
    System.err.println(message)
    return !GraphicsEnvironment.isHeadless() &&
        JOptionPane.showConfirmDialog(null, message, TITLE, JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION
}
