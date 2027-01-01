package com.moneymanager.di.params

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.presenter.core.Appearance
import com.moneymanager.presenter.core.TextSize
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** What a front end says of one database that it has open, for that database's graph. */
class DatabaseParams(
    val ledger: Ledger,
    /** Outlives the pages, and ends when they are done with. */
    val scope: CoroutineScope,
    val tasks: TaskManager = TaskManager(scope),
    /** Where pages read, which a test keeps to the thread that asks. */
    val dispatcher: CoroutineDispatcher = ioDispatcher,
    /** Every save that nobody waits for, which closing waits for. */
    val saves: SaveQueues = SaveQueues(scope, tasks),
    /** Why the database can't be left now, or null when it can. */
    val leaveProblem: suspend () -> String? = { null },
    /** Asked before the database is replaced under what is being saved. False leaves it as it is. */
    val beforeReplacing: suspend () -> Boolean = { true },
    val onTextSize: (TextSize) -> Unit = {},
    val onAppearance: (Appearance) -> Unit = {},
    /** Hears how many problems the app's own check found, each time that it ran. */
    val onOwnCheck: (found: Int) -> Unit = {},
    val openingSplash: () -> AutoCloseable? = { null },
)
