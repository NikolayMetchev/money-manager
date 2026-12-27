package com.moneymanager.importengineapi

import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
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
