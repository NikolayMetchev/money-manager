package com.moneymanager.csvimporter

import com.moneymanager.builtin.TYPED_PAY
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.sourceFileName
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.MatchingWindow
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.TYPED_PAY_MARK
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.PdfContent
import com.moneymanager.importengineapi.PdfMethod
import com.moneymanager.importengineapi.PdfPageContent
import com.moneymanager.importengineapi.PdfTextLine
import com.moneymanager.importengineapi.SheetContent
import com.moneymanager.importer.KeptFile
import com.moneymanager.pdf.PdfReadStep
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant

/** A file as it was found, and the account a person chose for it, if any. */
class SourceFile(
    name: String,
    val bytes: ByteArray,
    val account: AccountRecord? = null,
    /** A PDF's pages as a person typed them, counted from 0: in place of what was read from those pages. */
    val typed: Map<Int, List<String>> = emptyMap(),
) {
    val location: String = name
    val name: String = sourceFileName(name)
}

/** What came of reading a file. */
sealed interface FileReading {
    data class Read(
        val file: FileBatch,
    ) : FileReading

    /** No strategy fits it. */
    data object NotRecognised : FileReading

    /** It isn't a file the app can read, or isn't what its name says. */
    data class CannotRead(
        val reason: String,
    ) : FileReading

    /** More than one strategy fits it, so a person chooses, and the file is read again with that one alone. */
    data class Several(
        val strategies: List<String>,
    ) : FileReading
}

/**
 * Finds the strategy among [strategies] that fits [file] and reads it: every sheet it fits, so a workbook's sheets are one batch.
 * A PDF's text is read by [pdf], and its text rules make its one sheet; a SQLite file is read by [sqlite], and its strategy's
 * query makes its one sheet. Each row a rule can't read is in the batch's unread.
 */
suspend fun readFile(
    file: SourceFile,
    producedAt: Instant,
    strategies: List<Strategy> = builtInStrategies,
    pdf: PdfReader = PdfReader(),
    sqlite: SqliteFiles? = platformSqliteFiles(),
    /** Told what reading a PDF is doing. */
    onStep: suspend (PdfReadStep) -> Unit = {},
): FileReading {
    val kind = fileKindOf(file.name) ?: return FileReading.CannotRead("""The app doesn't read files called "${file.name}"""")
    if (kind == FileKind.PDF) return readPdf(file, producedAt, strategies, pdf, onStep)
    if (kind == FileKind.SQLITE) return readSqlite(file, producedAt, strategies, sqlite)
    val sheets =
        try {
            sheetsOf(kind, file.name, file.bytes)
        } catch (refusal: IllegalArgumentException) {
            return FileReading.CannotRead(refusal.message ?: "${file.name} can't be read as ${kind.name}")
        } catch (refusal: UnsupportedOperationException) {
            return FileReading.CannotRead(refusal.message ?: "${kind.name} files can't be read here")
        }
    val strategy = chooseOne(strategies.filter { strategy -> sheets.any { strategy.fits(it) } }) { return it }
    val read = sheets.filter { strategy.fits(it) }.associateWith { checkNotNull(strategy.heading(it)) }
    val output = strategy.read(read.flatMap { [sheet, heading] -> strategy.tableRows(sheet, heading) }, file.account)
    return FileReading.Read(
        FileBatch(
            file.location,
            sheets
                .flatMap { sheet -> sheet.rows.mapIndexed { index, values -> SourceRow(sheet.sheet, index) to values } }
                .toMap(),
            batchOf(strategy, output, file, producedAt),
            original = file.bytes,
            sheets =
                sheets.associate { sheet ->
                    sheet.sheet to SheetContent(sheet.sheetName ?: file.name, read[sheet]?.let { sheet.rows[it] }.orEmpty())
                },
            skipped = output.skipped,
        ),
    )
}

/** Whether a person typed the page as pay, which its own strategy reads whatever reads the rest of the file. */
private fun PdfPageContent.isTypedPay() = method == PdfMethod.TYPED && lines.firstOrNull()?.text?.trim() == TYPED_PAY_MARK

private suspend fun readPdf(
    file: SourceFile,
    producedAt: Instant,
    strategies: List<Strategy>,
    reader: PdfReader,
    onStep: suspend (PdfReadStep) -> Unit,
): FileReading {
    val candidates = strategies.filter { it.recognise?.kind == FileKind.PDF }
    val pages =
        try {
            fun text(lines: List<String>) = listOf(PdfPageContent(PdfMethod.TYPED, null, lines.map { PdfTextLine(it) }))

            // A scan read badly is read again, if no strategy reads what was read but one nearly fits it.
            reader.read(
                file.bytes,
                file.typed,
                matches = { lines ->
                    val text = text(lines)
                    candidates.any { candidate ->
                        val sheet = candidate.pdfSheet(text, file.name)
                        candidate.fits(sheet) && candidate.read(sheet.rows, file.account).unread.isEmpty()
                    }
                },
                plausible = { lines ->
                    val text = text(lines)
                    candidates.any { it.couldFit(it.pdfSheet(text, file.name)) }
                },
                onStep = onStep,
            )
        } catch (refusal: IllegalArgumentException) {
            return FileReading.CannotRead(refusal.message ?: "${file.name} can't be read as a PDF")
        } catch (refusal: UnsupportedOperationException) {
            return FileReading.CannotRead(refusal.message ?: "PDF files can't be read here")
        }

    // The pages keep their places, so that a cell leads to the page that it was found on.
    fun only(wanted: (PdfPageContent) -> Boolean) = pages.map { if (wanted(it)) it else PdfPageContent(it.method, it.tool, emptyList()) }
    val typedPay = pages.any { it.isTypedPay() }
    val others = only { !it.isTypedPay() }
    val sheets = candidates.associateWith { it.pdfSheet(others, file.name) }
    val fitting = if (typedPay && others.all { it.lines.isEmpty() }) emptyList() else candidates.filter { it.fits(sheets.getValue(it)) }
    val read = mutableListOf<Pair<Strategy, PdfSheet>>()
    if (!typedPay) {
        val strategy = chooseOne(fitting) { return it }
        read += strategy to sheets.getValue(strategy)
    } else {
        if (fitting.isNotEmpty()) {
            val strategy = chooseOne(fitting) { return it }
            read += strategy to sheets.getValue(strategy)
        }
        val typed = candidates.firstOrNull { it.name == TYPED_PAY.name } ?: TYPED_PAY
        read += typed to typed.pdfSheet(only { it.isTypedPay() }, file.name, sheet = read.size)
    }
    val outputs = read.map { [strategy, sheet] -> strategy.read(sheet.rows, file.account) }
    val output =
        StrategyOutput(
            outputs.flatMap { it.records },
            outputs.flatMap { it.entities },
            outputs.flatMap { it.orders },
            outputs.flatMap { it.unread },
            outputs.fold(emptyMap()) { all, one -> all + one.skipped },
            outputs.flatMap { it.problems },
        )
    return FileReading.Read(
        FileBatch(
            file.location,
            read
                .flatMapIndexed { number, [_, sheet] ->
                    sheet.cells.mapIndexed { index, values -> SourceRow(number, index) to values }
                }.toMap(),
            batchOf(read.first().first, output, file, producedAt),
            original = file.bytes,
            sheets = read.mapIndexed { number, [_, sheet] -> number to SheetContent(file.name, sheet.columns) }.toMap(),
            pdf = PdfContent(pages, read.fold(emptyMap()) { all, [_, sheet] -> all + sheet.origins }),
            skipped = output.skipped,
        ),
    )
}

private suspend fun readSqlite(
    file: SourceFile,
    producedAt: Instant,
    strategies: List<Strategy>,
    sqlite: SqliteFiles?,
): FileReading {
    sqlite ?: return FileReading.CannotRead("SQLite files can't be read here")
    val candidates = strategies.filter { it.recognise?.kind == FileKind.SQLITE }
    val sheets =
        try {
            sqlite.open(file.bytes) { database ->
                val tables = database.tables().toSet()
                candidates
                    .filter { tables.containsAll(it.recognise?.tables.orEmpty()) }
                    .mapNotNull { strategy ->
                        // A query the file's tables can't answer means the file isn't one of this strategy's.
                        val result =
                            try {
                                database.query(checkNotNull(strategy.query))
                            } catch (problem: CancellationException) {
                                throw problem
                            } catch (_: Exception) {
                                return@mapNotNull null
                            }
                        strategy to strategy.databaseSheet(result, file.name)
                    }.toMap()
            }
        } catch (refusal: IllegalArgumentException) {
            return FileReading.CannotRead(refusal.message ?: "${file.name} can't be read as a SQLite file")
        }
    val strategy = chooseOne(sheets.filter { [strategy, sheet] -> strategy.fits(sheet.rows) }.keys.toList()) { return it }
    val sheet = sheets.getValue(strategy)
    val output = strategy.read(sheet.rows, file.account)
    return FileReading.Read(
        FileBatch(
            file.location,
            sheet.cells.mapIndexed { index, values -> SourceRow(SQLITE_SHEET, index) to values }.toMap(),
            batchOf(strategy, output, file, producedAt),
            original = file.bytes,
            sheets = mapOf(SQLITE_SHEET to SheetContent(file.name, sheet.columns)),
            databaseRows = sheet.databaseRows,
            skipped = output.skipped,
        ),
    )
}

/** Whether each of the strategy's `if` holds for one of [rows]. */
internal fun Strategy.fits(rows: List<Row>): Boolean {
    val compiled = Compiled()
    return recognise?.conditions.orEmpty().all { condition -> rows.any { Evaluation(it, emptyMap(), compiled).holds(condition) } }
}

/** The one strategy that fits, or else what to say: none fits, or a person chooses among several. */

private inline fun chooseOne(
    fitting: List<Strategy>,
    otherwise: (FileReading) -> Nothing,
): Strategy =
    when (fitting.size) {
        0 -> otherwise(FileReading.NotRecognised)
        1 -> fitting.single()
        else -> otherwise(FileReading.Several(fitting.map { it.name }))
    }

private suspend fun batchOf(
    strategy: Strategy,
    output: StrategyOutput,
    file: SourceFile,
    producedAt: Instant,
): ImportBatch {
    val checksum = fileChecksum(file.identityBytes())
    return ImportBatch(
        source = SourceKey(checksum),
        comparison = strategy.comparison,
        producedAt = producedAt,
        reading = Reading(strategy.name, account = file.account, institution = strategy.institution),
        matchingWindow = strategy.settings.matchingWindow?.let { MatchingWindow(it) },
        records = output.records,
        entities = output.entities,
        unread = output.unread,
        orders = output.orders,
    )
}

/** What tells this file from others. A document typed by hand has its own content though it has no original file. */
private fun SourceFile.identityBytes(): ByteArray =
    if (bytes.isEmpty() && typed.isNotEmpty()) {
        typed.entries
            .sortedBy { it.key }
            .joinToString("\u001c") { [page, lines] -> "$page:" + lines.joinToString("\u001e") }
            .encodeToByteArray()
    } else {
        bytes
    }

/** [file] as it is kept before it is read, or if nothing reads it. */
suspend fun keptFile(
    file: SourceFile,
    time: Instant,
): KeptFile = KeptFile(SourceKey(fileChecksum(file.identityBytes())), file.location, file.bytes, time)

suspend fun fileChecksum(bytes: ByteArray): String =
    CryptographyProvider.Default
        .get(SHA256)
        .hasher()
        .hash(bytes)
        .toHexString()

/**
 * A file that says nothing only because it isn't known which account it is for is one a person is asked about, rather
 * than one that is added with all its rows unread.
 */
fun FileReading.askingForAccount(chosen: AccountRecord?): FileReading {
    if (this !is FileReading.Read || chosen != null || file.batch.records.isNotEmpty()) return this
    val noAccount = file.batch.unread.any { it.reason == ACCOUNT_NOT_CHOSEN }
    return if (noAccount) FileReading.CannotRead(ACCOUNT_NOT_CHOSEN) else this
}
