package com.moneymanager.csvimporter

import com.moneymanager.csv.CsvParseOptions
import com.moneymanager.csv.CsvParser
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.ofx.OfxDateTime
import com.moneymanager.ofx.OfxParser
import com.moneymanager.qif.QifParser
import com.moneymanager.qif.QifRecord
import com.moneymanager.xlsx.createXlsxParser

/** The kind of file [fileName] is, by its extension, or null if it is none the app reads. */
fun fileKindOf(fileName: String): FileKind? =
    when (fileName.substringAfterLast('.', "").lowercase()) {
        "csv", "tsv", "txt" -> FileKind.CSV
        "xlsx", "xls" -> FileKind.EXCEL
        "qif" -> FileKind.QIF
        "ofx", "qfx" -> FileKind.OFX
        "pdf" -> FileKind.PDF
        "sqlite", "db", "gnucash" -> FileKind.SQLITE
        else -> null
    }

/**
 * The sheets of a CSV, Excel, QIF or OFX file, every row as it is in the file. A CSV is one sheet, with whatever is above its
 * heading. A workbook has a sheet for each worksheet. A QIF or OFX file is one sheet of [QIF_COLUMNS] or [OFX_COLUMNS], with
 * the heading as its first row, so their strategies read columns like any other.
 */
fun sheetsOf(
    kind: FileKind,
    fileName: String,
    bytes: ByteArray,
): List<Table> =
    when (kind) {
        FileKind.CSV -> listOf(Table(kind, fileName, csvRows(bytes.decodeToString())))
        FileKind.EXCEL -> excelSheets(fileName, bytes)
        FileKind.QIF -> listOf(Table(kind, fileName, listOf(QIF_COLUMNS) + qifRows(bytes.decodeToString())))
        FileKind.OFX -> listOf(Table(kind, fileName, listOf(OFX_COLUMNS) + ofxRows(bytes)))
        FileKind.PDF, FileKind.SQLITE -> throw IllegalArgumentException("A ${kind.name} file has no sheets of rows")
    }

private fun csvRows(content: String): List<List<String>> {
    val parser = CsvParser()
    // The heading is found by the strategy, so every line is kept, including the ones above it.
    return parser.parse(content, CsvParseOptions(delimiter = parser.detectDelimiter(content), hasHeaders = false)).rows
}

private fun excelSheets(
    fileName: String,
    bytes: ByteArray,
): List<Table> {
    val parser = createXlsxParser()
    return parser.sheetNames(bytes).mapIndexed { index, name ->
        val sheet = parser.parse(bytes, name)
        Table(FileKind.EXCEL, fileName, listOf(sheet.headers) + sheet.rows, sheet = index, sheetName = name)
    }
}

/** The columns of a QIF file: one row per transaction, or per split of a split one. */
val QIF_COLUMNS = listOf("Date", "Amount", "Payee", "Memo", "Category", "Transfer Account", "Check Number", "Cleared", "Account")

private fun qifRows(content: String): List<List<String>> =
    QifParser()
        .parse(content)
        .records
        .filter { it.supported }
        .flatMap { record ->
            val fields = record.fields
            if (fields.splits.isEmpty()) {
                listOf(record.row(fields.amount, fields.category, fields.transferAccount, fields.memo))
            } else {
                // A split's own memo, else the transaction's.
                fields.splits.map { split -> record.row(split.amount, split.category, split.transferAccount, split.memo ?: fields.memo) }
            }
        }

private fun QifRecord.row(
    amount: String?,
    category: String?,
    transferAccount: String?,
    memo: String?,
): List<String> =
    listOf(
        fields.date,
        amount,
        fields.payee,
        memo,
        category,
        transferAccount,
        fields.checkNumber,
        fields.clearedStatus,
        accountName,
    ).map { it.orEmpty() }

/**
 * The columns of an OFX file: one row per `<STMTTRN>` of every bank and card statement in it. The posting time is split into
 * `Date` (yyyy-MM-dd), `Time` (HH:mm:ss) and `UTC Offset` (±HH:mm), so a strategy reads them with ordinary formats.
 */
val OFX_COLUMNS =
    listOf(
        "Date",
        "Time",
        "UTC Offset",
        "User Date",
        "Amount",
        "Type",
        "FITID",
        "Reference",
        "Check Number",
        "Name",
        "Memo",
        "Currency",
        "Original Currency",
        "Exchange Rate",
        "Account ID",
        "Bank ID",
        "Account Type",
        "Institution",
    )

private fun ofxRows(bytes: ByteArray): List<List<String>> {
    val document = OfxParser().parse(bytes)
    return document.statements.flatMap { statement ->
        statement.transactions.map { transaction ->
            val posted = transaction.datePosted?.let { OfxDateTime.parse(it) }
            listOf(
                posted?.date,
                posted?.time,
                posted?.utcOffset,
                transaction.dateUser?.let { OfxDateTime.parse(it) }?.date,
                transaction.amount,
                transaction.type,
                transaction.fitId,
                transaction.refNum,
                transaction.checkNum,
                transaction.name,
                transaction.memo,
                transaction.currency ?: statement.currency,
                transaction.originalCurrency,
                transaction.currencyRate,
                statement.accountId,
                statement.bankId,
                statement.accountType,
                document.institution,
            ).map { it.orEmpty() }
        }
    }
}
