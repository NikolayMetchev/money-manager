package com.moneymanager.pages.sources

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.imports.fileStrategies
import com.moneymanager.core.queries.PdfQueries
import com.moneymanager.core.queries.SourceItem
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.queries.SourceList
import com.moneymanager.core.queries.SourceState
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.OpenedFile
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.askingForAccount
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.core.strategy.fileKindOf
import com.moneymanager.core.strategy.nearness
import com.moneymanager.core.strategy.readFile
import com.moneymanager.core.strategy.whyNot
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** More files that aren't added than this aren't all tried against the strategies each time the list is shown. */
private const val MOST_TRIED = 50

/** What the files that aren't added are to the strategies of today. Each file is only read again when they change. */
internal class UnreadFiles(
    private val database: MoneyManagerDatabase,
) {
    private val read = mutableMapOf<Long, Pair<List<Strategy>, FileReading>>()
    private val told = mutableMapOf<Long, Pair<List<Strategy>, UnreadFile>>()

    /** Null if the file isn't kept. */
    suspend fun of(source: SourceItem): UnreadFile? {
        val strategies = database.fileStrategies()
        told[source.id]?.takeIf { it.first == strategies }?.let { return it.second }
        val file = file(source) ?: return null
        val reading = reading(source.id, file, strategies)
        val kind = fileKindOf(source.name)
        val ofKind = strategies.filter { it.recognise?.kind == kind }
        val near =
            // A file that a strategy fits says why it isn't added, so how near others are says nothing.
            if (reading != FileReading.NotRecognised) {
                emptyList()
            } else {
                runCatchingCancellable {
                    withContext(ioDispatcher) { OpenedFile(file).nearness(ofKind).map(::nearLine) }
                }.getOrDefault(emptyList())
            }
        val says =
            when (reading) {
                is FileReading.Read -> "${reading.file.batch.reading.strategy} reads it. It only has to be added."
                FileReading.NotRecognised -> "Nothing recognises this file."
                is FileReading.Several -> "Several strategies fit it: ${reading.strategies.joinToString()}"
                is FileReading.CannotRead -> reading.whyNot()
            }
        val unread =
            UnreadFile(
                says,
                reading is FileReading.Read,
                reading != FileReading.NotRecognised,
                near,
                ofKind.map { it.name }.sortedBy { it.lowercase() },
                newName(source.name),
            )
        told[source.id] = strategies to unread
        return unread
    }

    /** The files of [list] that aren't added and that a strategy reads now, by strategy. */
    suspend fun nowRead(list: SourceList): List<NowRead> {
        val waiting =
            list.sources
                .filter { it.kind == SourceKind.FILE && it.state == SourceState.NOT_ADDED }
                .take(MOST_TRIED)
        if (waiting.isEmpty()) return emptyList()
        val strategies = database.fileStrategies()
        return waiting
            .mapNotNull { source ->
                val file = file(source) ?: return@mapNotNull null
                val reading = reading(source.id, file, strategies) as? FileReading.Read ?: return@mapNotNull null
                reading.file.batch.reading.strategy to source.key
            }.groupBy({ it.first }, { it.second })
            .map { [strategy, sources] -> NowRead(strategy, sources.toSet()) }
    }

    private suspend fun file(source: SourceItem): SourceFile? =
        database.filesQueries
            .originalFile(source.id)
            .awaitAsOneOrNull()
            ?.let { SourceFile(source.name, it) }

    private suspend fun reading(
        source: Long,
        file: SourceFile,
        strategies: List<Strategy>,
    ): FileReading {
        read[source]?.takeIf { it.first == strategies }?.let { return it.second }
        val reading =
            runCatchingCancellable {
                withContext(ioDispatcher) { readFile(file, Clock.System.now(), strategies).askingForAccount(null) }
            }.getOrElse { FileReading.CannotRead(it.message ?: "It can't be read") }
        read[source] = strategies to reading
        return reading
    }

    /** The file's name without its ending, or with a number after it where a strategy has that name. */
    private suspend fun newName(file: String): String {
        val taken = (StrategyFiles(database).stored().map { it.name } + builtInStrategies.map { it.name }).map { it.lowercase() }
        val name = file.substringBeforeLast('.').ifBlank { file }
        return generateSequence(1) { it + 1 }
            .map { if (it == 1) name else "$name $it" }
            .first { it.lowercase() !in taken }
    }
}

/** The text of a PDF line by line, a page at a time, to correct it. */
data class Typing(
    val name: String,
    /** The lines of each page, as last typed or else as read. */
    val pages: List<List<String>>,
    /** The pages that were typed before, counted from 0. */
    val typed: Set<Int>,
)

/** What [source] starts its typing with. Null if it isn't a PDF that is kept. */
internal suspend fun MoneyManagerDatabase.typingOf(
    source: SourceItem,
    typed: Map<Int, List<String>>,
): Typing? {
    val bytes = filesQueries.originalFile(source.id).awaitAsOneOrNull() ?: return null
    val pdfs = PdfQueries(this)
    val count = pdfs.pageCount(source.id)
    val read =
        if (count > 0) {
            (0 until count).map { index ->
                pdfs
                    .page(source.id, index)
                    ?.lines
                    ?.map { it.text }
                    .orEmpty()
            }
        } else {
            // A file that nothing has read is read now. A page that nothing can read is left to be typed.
            runCatchingCancellable {
                withContext(ioDispatcher) {
                    OpenedFile(SourceFile(source.name, bytes)).pages().map { page -> page.lines.map { it.text } }
                }
            }.getOrDefault(emptyList())
        }
    val length = maxOf(read.size, (typed.keys.maxOrNull() ?: -1) + 1, 1)
    return Typing(source.name, List(length) { typed[it] ?: read.getOrNull(it).orEmpty() }, typed.keys)
}
