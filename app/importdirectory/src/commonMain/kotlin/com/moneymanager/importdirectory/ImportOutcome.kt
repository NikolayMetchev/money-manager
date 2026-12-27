package com.moneymanager.importdirectory

/** What became of one folder, file or connection of a run. */
enum class RunStatus {
    ADDED,
    CHANGED,
    REMOVED,
    UNCHANGED,

    /** Left as it was, because a person has to say something first; an [Attention] says what. */
    HELD,
    FAILED,

    /** A folder on another device's disk, which only that device can look in. */
    ELSEWHERE,

    /** The strategy that read the file is gone, so it can't be read again. */
    NO_STRATEGY,
}

/** Something that only a person can settle. Nothing was guessed. */
data class Attention(
    val kind: AttentionKind,
    val subject: String,
    val reason: String,
)

enum class AttentionKind {
    /** A file that no strategy fits, several do, or that can't be read. */
    FILE,

    /** Saving would replace a file, and transactions would disappear with it. */
    REPLACES,

    /** Saving would do more than add, so a person has to see what it does first. */
    WAITS,

    /** Rows of a file, or items of a download, that a rule couldn't read. */
    UNREAD,

    /** A record that isn't counted until a person says what it is. */
    SET_ASIDE,

    /** A person's decision whose record is gone. */
    DECISION,

    /** A connection without its secrets, or with a credentials file that stays locked. */
    CONNECTION,

    /** A folder, connection or file that failed. */
    FAILED,
}

data class FolderOutcome(
    val folder: String,
    val status: RunStatus,
)

data class FileOutcome(
    val folder: String?,
    val file: String,
    val status: RunStatus,
    val new: Int = 0,
    val changed: Int = 0,
    val gone: Int = 0,
    val same: Int = 0,
    val unread: Int = 0,
)

data class DownloadOutcome(
    val connection: String,
    val strategy: String,
    val status: RunStatus,
    val records: Int = 0,
)

data class ImportOutcome(
    val folders: List<FolderOutcome>,
    val files: List<FileOutcome>,
    val downloads: List<DownloadOutcome>,
    val transactionsMade: Int,
    val transactionsChanged: Int,
    val transactionsRemoved: Int,
    /** Pairs that may be one event, waiting on the "Are these one?" question. */
    val matchSuggestions: Int,
    val accountSuggestions: Int,
    val attention: List<Attention>,
)
