package com.moneymanager.tui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import co.touchlab.kermit.Logger
import com.moneymanager.tasks.TaskManager
import com.moneymanager.terminal.TasksInterruptedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job

private val logger = Logger.withTag("TerminalController")

/** The dialog that asks for a database to open. */
class DatabaseChoice(
    suggested: String,
    /** Whether Escape goes back to the database that was open. */
    val cancellable: Boolean,
) {
    val editor = LineEditor(suggested)
}

private sealed interface Leave {
    data object Quit : Leave

    data class Switch(
        val location: String?,
    ) : Leave
}

/** The database that is open now, with its pages. */
class TerminalDatabase internal constructor(
    internal val opened: OpenDatabase,
    internal val session: Session,
) {
    internal val ledger
        get() = checkNotNull(opened.databases.current.value)

    internal val location
        get() =
            opened.databases.current.value
                ?.location
}

/** Opens, switches and closes databases, one at a time, until the person quits. */
class TerminalController(
    private val host: TerminalHost,
) {
    val prompter = DialogPrompter()

    var database: TerminalDatabase? by mutableStateOf(null)
        private set

    /** What is going on while no page can be used. */
    var busy: String? by mutableStateOf("Opening")
        private set

    var choice: DatabaseChoice? by mutableStateOf(null)
        private set

    private val leaving = Channel<Leave>(Channel.CONFLATED)
    private var running: Job? = null
    private var interrupted = false

    /**
     * Runs until the person quits and the database is closed, and returns what couldn't be done with the cloud on the
     * way. Throws [TasksInterruptedException] when the person quit twice with Ctrl-C.
     */
    suspend fun run(): String? {
        running = currentCoroutineContext().job
        var location: String? = null
        var previous: String? = null
        var problem: String? = null
        try {
            while (true) {
                var leave: Leave? = null
                busy = "Opening"
                try {
                    val trouble =
                        host.withDatabase(location, prompter) { opened ->
                            previous =
                                opened.databases.current.value
                                    ?.location
                            coroutineScope {
                                val session = Session(opened, TaskManager(this), this, ::open)
                                val ledger = checkNotNull(opened.databases.current.value)
                                val locked = opened.cloud.binding(ledger.location)?.behind == true
                                if (!locked &&
                                    !session
                                        .pages(ledger)
                                        .statusQueries
                                        .status()
                                        .setUp
                                ) {
                                    session.open(WizardRef)
                                }
                                // Keys are refused while busy, so the database is shown only once that is over: a key pressed
                                // as soon as it is seen would otherwise be lost.
                                busy = null
                                database = TerminalDatabase(opened, session)
                                leave = leaving.receive()
                                // What is still being saved is written before the database closes.
                                session.saves.dropAsking()
                                busy = "Saving"
                                val _ = session.saves.changes().first { !it.busy }
                                database = null
                                choice = null
                                busy = "Closing"
                                coroutineContext.cancelChildren()
                            }
                        }
                    if (trouble != null) {
                        problem = trouble
                        prompter.error(trouble)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (expected: Exception) {
                    logger.w(expected) { "Couldn't open or close a database" }
                    prompter.error(expected.message ?: expected.toString())
                } finally {
                    database = null
                }
                val next = leave ?: choose(previous)
                if (next !is Leave.Switch) break
                location = next.location ?: previous
            }
        } catch (cancelled: CancellationException) {
            throw if (interrupted) TasksInterruptedException() else cancelled
        }
        return problem
    }

    // Nothing is open: ask until there is a path, or the person goes back or quits.
    private suspend fun choose(previous: String?): Leave {
        busy = null
        choice = DatabaseChoice(host.suggested().orEmpty(), cancellable = previous != null)
        val leave = leaving.receive()
        choice = null
        return leave
    }

    /** Shows the dialog to open another database. */
    fun chooseDatabase() {
        val open = database ?: return
        val suggested =
            open.opened.databases.current.value
                ?.location
        choice = DatabaseChoice(suggested.orEmpty(), cancellable = true)
    }

    fun cancelChoice() {
        val current = choice ?: return
        if (database != null) {
            choice = null
        } else if (current.cancellable) {
            val _ = leaving.trySend(Leave.Switch(null))
        }
    }

    fun open(location: String) {
        // What went wrong with the last one is nothing to do with this one.
        prompter.notice = null
        val _ = leaving.trySend(Leave.Switch(location))
    }

    fun quit() {
        val _ = leaving.trySend(Leave.Quit)
    }

    /** Ctrl-C: quits, and at the second press at once. */
    fun interrupt() {
        prompter.dismiss()
        if (interrupted) {
            running?.cancel()
            return
        }
        interrupted = true
        quit()
    }
}
