package com.moneymanager.importdirectory

import com.moneymanager.apiimporter.DownloadFile
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.askingForAccount
import com.moneymanager.csvimporter.keptFile
import com.moneymanager.csvimporter.readFile
import com.moneymanager.csvimporter.whyNot
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importer.keep
import com.moneymanager.pdf.PdfReadStep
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
        val counted = "File ${index + 1} of ${files.size}"
        scope.report(counted, index.toFloat() / files.size)
        val onStep = scope.reportingSteps(counted, file.location, index, files.size)
        runCatchingCancellable {
            val time = clock()
            val download =
                file.takeIf { it.name.endsWith(".json", ignoreCase = true) }?.let {
                    DownloadFile.read(it.bytes.decodeToString())
                }
            if (download == null) {
                database.keep(listOf(keptFile(file, time)))
                adding += adding(file, strategies, time, onStep)
            } else {
                adding += addingDownload(download, time)
            }
        }.onFailure { failed ->
            adding +=
                Adding(
                    nothing().found,
                    files = listOf(FileOutcome(null, file.location, RunStatus.FAILED)),
                    attention = listOf(Attention(AttentionKind.FILE, file.location, failed.message ?: "It can't be read")),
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
    val readAs = strategy ?: question.readAs
    val strategies = fileStrategies().let { all -> readAs?.let { all.chosen(it) } ?: all }
    val chosen = account ?: question.account
    val file = SourceFile(question.file.location, question.file.bytes, chosen, question.file.typed)
    val others = adding.questions.filterNot { it === question }
    return when (val reading = readFile(file, clock(), strategies).askingForAccount(chosen)) {
        is FileReading.Read -> {
            val found =
                question.waiting?.let { adding.found.answered(it, reading.file) }
                    ?: (adding.found + FolderScan.of(database, adding.found.time, files = listOf(reading.file)))
            val origin = reading.file.batch.source to Origin(question.folder, file.location)
            adding.with(found, adding.origins + origin, others)
        }

        else -> {
            val asked = Question(question.folder, question.path, file, reading, chosen, question.waiting, readAs)
            database.keepWaitingForAccount(asked)
            adding.with(questions = others + asked)
        }
    }
}

/** Why [this] is asked about. */
fun Question.reason(): String = reading.whyNot()

/** [this] without the file of [source], whether it was read or is asked about. */
suspend fun Adding.without(source: SourceKey): Adding =
    leavingOut(source).with(questions = questions.filterNot { it.sourceKey() == source })

/** The source that [this] would be, by which a kept file is known. */
suspend fun Question.sourceKey(): SourceKey = keptFile(file, Instant.DISTANT_PAST).source

/**
 * The strategy called [name] alone, to read a file as a person says. Its conditions aren't asked, as a person chose it;
 * the file's columns still have to be those that it reads.
 */
internal fun List<Strategy>.chosen(name: String): List<Strategy> =
    filter { it.name.equals(name, ignoreCase = true) }
        .map { it.copy(recognise = it.recognise?.copy(conditions = emptyList())) }

private suspend fun ImportRun.adding(
    file: SourceFile,
    strategies: List<Strategy>,
    time: Instant,
    onStep: suspend (PdfReadStep) -> Unit,
): Adding {
    val stamp = ChangeStamp(time, device)
    return when (val reading = readFile(file, time, strategies, onStep = onStep).askingForAccount(file.account)) {
        is FileReading.Read -> {
            Adding(
                FolderScan.of(database, stamp, files = listOf(reading.file)),
                mapOf(reading.file.batch.source to Origin(null, file.location)),
            )
        }

        else -> {
            val question = Question(null, file.location, file, reading)
            database.keepWaitingForAccount(question)
            Adding(FolderScan.of(database, stamp), questions = listOf(question))
        }
    }
}
