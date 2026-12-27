package com.moneymanager.cli

import com.github.ajalt.mordant.rendering.Widget
import com.github.ajalt.mordant.table.table
import com.moneymanager.importdirectory.Attention
import com.moneymanager.importdirectory.AttentionKind
import com.moneymanager.importdirectory.ImportOutcome
import com.moneymanager.importdirectory.RunStatus
import kotlinx.serialization.Serializable

@Serializable
internal data class ImportJson(
    val folders: List<FolderRunJson>,
    val files: List<FileRunJson>,
    val downloads: List<DownloadRunJson>,
    val transactions: TransactionCountsJson,
    val suggestions: SuggestionCountsJson,
    val needsAttention: List<AttentionJson>,
)

@Serializable
internal data class FolderRunJson(
    val folder: String,
    val status: String,
)

@Serializable
internal data class FileRunJson(
    /** Null for a file that was read again. */
    val folder: String?,
    val file: String,
    val status: String,
    val new: Int,
    val changed: Int,
    val gone: Int,
    val same: Int,
    val unreadRows: Int,
)

@Serializable
internal data class DownloadRunJson(
    val connection: String,
    val strategy: String,
    val status: String,
    val records: Int,
)

@Serializable
internal data class TransactionCountsJson(
    val made: Int,
    val changed: Int,
    val removed: Int,
)

@Serializable
internal data class SuggestionCountsJson(
    val matches: Int,
    val accounts: Int,
)

@Serializable
internal data class AttentionJson(
    val kind: String,
    val subject: String,
    val reason: String,
)

private val RunStatus.json: String
    get() =
        when (this) {
            RunStatus.ADDED -> "added"
            RunStatus.CHANGED -> "changed"
            RunStatus.REMOVED -> "removed"
            RunStatus.UNCHANGED -> "unchanged"
            RunStatus.HELD -> "held"
            RunStatus.FAILED -> "failed"
            RunStatus.ELSEWHERE -> "elsewhere"
            RunStatus.NO_STRATEGY -> "noStrategy"
        }

private val AttentionKind.json: String
    get() =
        when (this) {
            AttentionKind.FILE -> "file"
            AttentionKind.REPLACES -> "replaces"
            AttentionKind.WAITS -> "waits"
            AttentionKind.UNREAD -> "unread"
            AttentionKind.SET_ASIDE -> "setAside"
            AttentionKind.DECISION -> "decision"
            AttentionKind.CONNECTION -> "connection"
            AttentionKind.FAILED -> "failed"
        }

private fun Attention.toJson() = AttentionJson(kind.json, subject, reason)

internal fun ImportOutcome.toJson() =
    ImportJson(
        folders.map { FolderRunJson(it.folder, it.status.json) },
        files.map { FileRunJson(it.folder, it.file, it.status.json, it.new, it.changed, it.gone, it.same, it.unread) },
        downloads.map { DownloadRunJson(it.connection, it.strategy, it.status.json, it.records) },
        TransactionCountsJson(transactionsMade, transactionsChanged, transactionsRemoved),
        SuggestionCountsJson(matchSuggestions, accountSuggestions),
        attention.map { it.toJson() },
    )

internal fun importTable(result: ImportJson): Widget =
    table {
        header { row("Kind", "Name", "Status", "Detail") }
        body {
            result.folders.forEach { row("folder", it.folder, it.status, "") }
            result.files.forEach {
                row("file", it.file, it.status, "${it.new} new, ${it.changed} changed, ${it.gone} gone, ${it.same} the same")
            }
            result.downloads.forEach { row("connection", it.connection, it.status, "${it.records} new") }
            val made = result.transactions
            row("transactions", "", "", "${made.made} made, ${made.changed} changed, ${made.removed} removed")
            result.needsAttention.forEach { row("attention", it.subject, it.kind, it.reason) }
        }
    }
