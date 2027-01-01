package com.moneymanager.ui.foundation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskState
import com.moneymanager.tasks.TaskStatus
import com.moneymanager.tasks.formatElapsedTime
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Verdict
import com.moneymanager.ui.components.Words
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** How many finished tasks stay in sight, until they are dismissed. */
private const val FINISHED_SHOWN = 2

/** The one place where long work is shown (docs/v2/design/ui/README.md, "Long work"), and can be stopped. */
@Composable
internal fun TaskStrip(
    manager: TaskManager,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    /** What a finished task's message leads to, if anything. */
    leadsTo: (Long) -> PageAction? = { null },
) {
    val tasks by manager.tasks.collectAsState()
    var dismissed by remember { mutableStateOf(emptySet<Long>()) }
    val top = tasks.filter { it.parentId == null && it.id !in dismissed }
    val [running, finished] = top.partition { it.isRunning }
    val shown = running + finished.takeLast(FINISHED_SHOWN)
    if (shown.isEmpty()) return
    var seconds by remember { mutableIntStateOf(0) }
    if (running.isNotEmpty()) {
        LaunchedEffect(Unit) {
            while (true) {
                delay(1.seconds)
                seconds++
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
        Rule()
        Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            shown.sortedBy { it.id }.forEach { task ->
                val children = tasks.filter { it.parentId == task.id }
                if (task.isRunning) {
                    val elapsed = remember(task.id, seconds) { formatElapsedTime(task.elapsed()) }
                    RunningTask(
                        task,
                        children,
                        elapsed,
                        onStop = if (interactive && task.stoppable) ({ manager.cancel(task.id) }) else null,
                    )
                } else {
                    val dismiss = if (interactive) PageAction("Dismiss") { dismissed = dismissed + task.id } else null
                    FinishedTask(task, if (interactive) leadsTo(task.id) else null, dismiss)
                }
                children.filter { it.status == TaskStatus.FAILED }.forEach {
                    Verdict(Standing.DIFFERS, it.title, reason = it.progress.detail)
                }
                task.issues.forEach { Words(it, style = Theme.type.small, color = Theme.colours.wrong) }
            }
        }
    }
}

@Composable
private fun RunningTask(
    task: TaskState,
    children: List<TaskState>,
    elapsed: String,
    onStop: (() -> Unit)?,
) {
    Loading(
        what = "${task.title}: ${task.progress.detail}",
        done = fraction(task, children),
        stop = onStop?.let { PageAction("Stop", run = it) },
    )
    val done = if (children.isEmpty()) "" else "  ·  ${children.count { !it.isRunning }} of ${children.size} done"
    Words("Elapsed $elapsed$done", style = Theme.type.small, color = Theme.colours.quiet)
    children.filter { it.isRunning }.forEach {
        Loading(Modifier.padding(start = 16.dp), what = "${it.title}: ${it.progress.detail}", done = it.progress.fraction)
    }
}

/** A task that counts its parts also moves as the part that is running does. */
private fun fraction(
    task: TaskState,
    children: List<TaskState>,
): Float? {
    val done = task.progress.processed ?: return task.progress.fraction
    val total = task.progress.total?.takeIf { it > 0 } ?: return task.progress.fraction
    val part = children.lastOrNull { it.isRunning }?.progress?.fraction ?: 0f
    return ((done + part) / total).coerceIn(0f, 1f)
}

@Composable
private fun FinishedTask(
    task: TaskState,
    leads: PageAction?,
    dismiss: PageAction?,
) {
    val took = "Took ${formatElapsedTime(task.elapsed())}"
    if (task.status == TaskStatus.FAILED) {
        Verdict(Standing.DIFFERS, task.title, reason = "${task.progress.detail}  ·  $took", actions = listOfNotNull(leads, dismiss))
    } else {
        Notice("${task.title}: ${task.progress.detail}  ·  $took", action = dismiss, leads = leads)
    }
}
