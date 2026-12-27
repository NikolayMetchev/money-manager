package com.moneymanager.importer

import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.recognise
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

class FileBatch(
    val fileName: String,
    val rows: Map<SourceRow, List<String>>,
    val batch: ImportBatch,
    val original: ByteArray,
    val sheets: Map<Int, SheetContent> = emptyMap(),
    val pdf: PdfContent? = null,
    val databaseRows: Map<SourceRow, Set<DatabaseRow>> = emptyMap(),
    val catalogueName: String? = null,
    /** Rows a rule left out, with the reason it gave. They are not imported. */
    val skipped: Map<SourceRow, String> = emptyMap(),
)

@Serializable
data class SheetContent(
    val name: String,
    val columns: List<String>,
)

@Serializable
data class DatabaseRow(
    val table: String,
    val key: String,
)

@Serializable
enum class PdfMethod { PARSED, OCR, TYPED }

@Serializable
data class PdfLineBox(
    val left: Long,
    val top: Long,
    val right: Long,
    val bottom: Long,
)

@Serializable
data class PdfTextLine(
    val text: String,
    val box: PdfLineBox? = null,
)

@Serializable
data class PdfPageContent(
    val method: PdfMethod,
    val tool: String?,
    val lines: List<PdfTextLine>,
)

@Serializable
data class PdfLineAddress(
    val page: Int,
    val line: Int,
)

@Serializable
data class PdfContent(
    val pages: List<PdfPageContent>,
    val cellOrigins: Map<Place.Cell, PdfLineAddress>,
)

/**
 * One save: files to read, sources to remove, restore or erase, and a person's edits and decisions, all applied as one change or
 * not at all. Decisions are withdrawn first, then files are read, then sources change, then edits, typed records and new
 * decisions, so a form can edit an account and decide about the records it just read. [time] says on which device too.
 * What it all means for the transactions is worked out once, at the end.
 */
data class ImportRequest(
    val files: List<FileBatch> = emptyList(),
    val time: ChangeStamp,
    val sourceChanges: Map<SourceKey, SourceChange> = emptyMap(),
    val edits: List<Edit> = emptyList(),
    val decisions: List<RequestDecision> = emptyList(),
    val downloads: List<DownloadBatch> = emptyList(),
    val folderLinks: List<FolderLink> = emptyList(),
    val keepReplacedSources: Set<SourceKey> = emptySet(),
    /** Payments, exchanges, fees and parts that a person typed, saved before the new decisions, which can be about them. */
    val typed: List<TypedRecord> = emptyList(),
    /** The change that this request undoes, which is kept with the change that saving it makes. */
    val undoes: Long? = null,
)

fun recognise(file: FileBatch): List<Record> = recognise(file.batch)
