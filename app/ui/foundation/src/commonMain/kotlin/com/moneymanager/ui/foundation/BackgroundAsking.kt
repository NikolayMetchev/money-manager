package com.moneymanager.ui.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import com.moneymanager.tasks.TaskManager
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.QueueEdit
import com.moneymanager.ui.components.rememberAsking

/**
 * An [Asking] for what takes too long to wait on a page for. Each piece of its work is a task, so it goes on when the
 * page is left, and its question is asked wherever the person is then. Null where there are no tasks.
 */
val LocalBackgroundAsking = compositionLocalOf<Asking?> { null }

@Composable
internal fun rememberBackgroundAsking(
    tasks: TaskManager,
    queue: QueueEdit?,
): Asking {
    val started = remember(tasks) { mutableIntStateOf(0) }
    return rememberAsking(tasks, queue) { title, doing, work ->
        // A task keeps its key until it is quite over, and the next may be asked for before that.
        val _ = tasks.start("asking ${started.intValue++}", title, doing) { work() }
    }
}
