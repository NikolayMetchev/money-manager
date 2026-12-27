package com.moneymanager.importengineapi

import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import kotlinx.datetime.plus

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
