package com.moneymanager.core.imports

import com.moneymanager.core.engine.keep
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.FolderScan
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.askingForAccount
import com.moneymanager.core.strategy.keptFile
import com.moneymanager.core.strategy.readFile
import com.moneymanager.core.strategy.whyNot
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Reads files that a person added by hand. Each is kept first, so that none is lost, but nothing of what they say is saved.
 * One that fails never stops the rest.
 */
suspend fun ImportRun.prepareFiles(
    scope: TaskScope,
    files: List<SourceFile>,
    clock: () -> Instant = { Clock.System.now() },
): Adding {
    val strategies = fileStrategies()
    var adding = nothing()
    for ([index, file] in files.withIndex()) {
        scope.report("File ${index + 1} of ${files.size}", index.toFloat() / files.size)
        runCatchingCancellable {
            val time = clock()
            database.keep(listOf(keptFile(file, time)))
            adding += adding(file, strategies, time)
        }.onFailure { failed ->
            adding +=
                Adding(
                    nothing().found,
                    files = listOf(FileOutcome(null, file.name, RunStatus.FAILED)),
                    attention = listOf(Attention(AttentionKind.FILE, file.name, failed.message ?: "It can't be read")),
                )
        }
    }
    return adding
}

/**
 * [adding] with a person's answer to [question]: the account the file is for, or which strategy reads it. The file isn't
 * fetched again. When it still can't be read, the question stays, with the new reason.
 */
suspend fun ImportRun.answer(
    adding: Adding,
    question: Question,
    account: AccountRecord? = null,
    strategy: String? = null,
    clock: () -> Instant = { Clock.System.now() },
): Adding {
    val strategies =
        fileStrategies().filter { strategy == null || it.name.equals(strategy, ignoreCase = true) }
    val chosen = account ?: question.account
    val file = SourceFile(question.file.name, question.file.bytes, chosen, question.file.typed)
    val others = adding.questions.filterNot { it === question }
    return when (val reading = readFile(file, clock(), strategies).askingForAccount(chosen)) {
        is FileReading.Read -> {
            val found =
                question.waiting?.let { adding.found.answered(it, reading.file) }
                    ?: (adding.found + FolderScan.of(database, adding.found.time, files = listOf(reading.file)))
            val origin = reading.file.batch.source to Origin(question.folder, question.path)
            adding.with(found, adding.origins + origin, others)
        }

        else -> {
            val asked = Question(question.folder, question.path, file, reading, chosen, question.waiting)
            adding.with(questions = others + asked)
        }
    }
}

/** Why [this] is asked about. */
fun Question.reason(): String = reading.whyNot()

private suspend fun ImportRun.adding(
    file: SourceFile,
    strategies: List<Strategy>,
    time: Instant,
): Adding {
    val stamp = ChangeStamp(time, device)
    return when (val reading = readFile(file, time, strategies).askingForAccount(file.account)) {
        is FileReading.Read -> {
            Adding(
                FolderScan.of(database, stamp, files = listOf(reading.file)),
                mapOf(reading.file.batch.source to Origin(null, file.name)),
            )
        }

        else -> {
            Adding(FolderScan.of(database, stamp), questions = listOf(Question(null, file.name, file, reading)))
        }
    }
}
