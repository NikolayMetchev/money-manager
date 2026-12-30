package com.moneymanager.importdirectory

import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.WaitingFile
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.RequestDecision

/**
 * What one run would add: files, folders, downloads and files to read again, all read and none of it saved. It is added as one
 * change, after one report: [ImportRun.preview] and then [ImportRun.confirm]. What a person answers makes a new one, with
 * nothing fetched or read again.
 */
class Adding(
    val found: FolderScan,
    /** Where each source of [found] comes from. */
    internal val origins: Map<SourceKey, Origin> = emptyMap(),
    /** Files that weren't read, which a person may be able to help with. */
    val questions: List<Question> = emptyList(),
    internal val folders: List<PreparedFolder> = emptyList(),
    val downloads: List<PreparedConnection> = emptyList(),
    /** What is already decided: files left as they are, and connections held back. */
    internal val files: List<FileOutcome> = emptyList(),
    internal val downloadOutcomes: List<DownloadOutcome> = emptyList(),
    internal val attention: List<Attention> = emptyList(),
    /** The sources of folders and connections that are added without asking. See [ImportRun.addUnasked]. */
    internal val unasked: Set<SourceKey> = emptySet(),
    /** Connections that are held until a person agrees to where their secrets go. See [ImportRun.agree]. */
    val toAgree: List<ServerAgreement> = emptyList(),
) {
    /** Whether a file of a folder would take the place of one that is there. */
    suspend fun replacesFiles(): Boolean = found.replacements().isNotEmpty()

    /** Whether there is nothing to save. What needs a person is said by [ImportRun.confirm] all the same. */
    val isEmpty: Boolean get() = found.isEmpty

    /** This with more in it. What [other] says of a file, folder or connection takes the place of what this said. */
    operator fun plus(other: Adding): Adding {
        val seen = other.origins.values.map { it.folder to it.name } + other.questions.map { it.folder to it.file.location }

        // Two files brought by hand can share a name, so only the same content replaces the question about one.
        fun Question.isAskedAgain(): Boolean =
            if (folder !=
                null
            ) {
                folder to file.location in seen
            } else {
                other.questions.any { it.folder == null && it.file.bytes.contentEquals(file.bytes) }
            }
        return Adding(
            found + other.found,
            origins + other.origins,
            questions.filterNot { it.isAskedAgain() } + other.questions,
            (other.folders + folders).distinctBy { it.name },
            (other.downloads + downloads).distinctBy { it.source },
            (files + other.files).distinct(),
            (downloadOutcomes + other.downloadOutcomes).distinct(),
            (attention + other.attention).distinct(),
            unasked + other.unasked,
            (other.toAgree + toAgree).distinctBy { it.connection },
        )
    }

    /** Without the file or download of [source], which stays where it is. */
    fun leavingOut(source: SourceKey): Adding = with(found = found.leaving(source))

    /** Without the file that [question] asks about, which stays where it is. */
    fun leavingOut(question: Question): Adding = with(questions = questions - question)

    /** With what a person changed beside adding, such as "It is one I have". */
    fun changing(
        edits: List<Edit>,
        decisions: List<RequestDecision> = emptyList(),
    ): Adding = with(found = found.changing(edits, decisions))

    fun asking(agreements: List<ServerAgreement>): Adding =
        Adding(found, origins, questions, folders, downloads, files, downloadOutcomes, attention, unasked, toAgree + agreements)

    /** With more that a person is told about this run. */
    internal fun noting(
        files: List<FileOutcome>,
        downloadOutcomes: List<DownloadOutcome>,
        attention: List<Attention>,
    ): Adding =
        Adding(
            found,
            origins,
            questions,
            folders,
            downloads,
            this.files + files,
            this.downloadOutcomes + downloadOutcomes,
            this.attention + attention,
            unasked,
            toAgree,
        )

    /** Without what was said when [connection] was held, to say it anew. */
    fun withoutHeld(connection: String): Adding =
        Adding(
            found,
            origins,
            questions,
            folders,
            downloads,
            files,
            downloadOutcomes.filterNot { it.connection == connection && it.status == RunStatus.HELD },
            attention.filterNot { it.kind == AttentionKind.CONNECTION && it.subject == connection },
            unasked,
            toAgree.filterNot { it.connection == connection },
        )

    internal fun with(
        found: FolderScan = this.found,
        origins: Map<SourceKey, Origin> = this.origins,
        questions: List<Question> = this.questions,
    ): Adding = Adding(found, origins, questions, folders, downloads, files, downloadOutcomes, attention, unasked, toAgree)
}

/** The folder a source was found in, if any, and what to call it. */
data class Origin(
    val folder: String?,
    val name: String,
)

/** A file that wasn't read: no strategy fits it, several do, or something is missing. */
class Question(
    val folder: String?,
    /** Where it is inside the folder, or its name. */
    val path: String,
    val file: SourceFile,
    val reading: FileReading,
    /** The account a person chose for it before. */
    internal val account: AccountRecord? = file.account,
    internal val waiting: WaitingFile? = null,
    /** The strategy that a person chose to read it with, if any. */
    internal val readAs: String? = null,
)

/** A folder of the run: looked through, or with what became of looking. */
data class PreparedFolder(
    val name: String,
    val status: RunStatus? = null,
)

/** A download that is kept and isn't added. */
class PreparedConnection(
    val connection: String,
    val strategy: String,
    val source: SourceKey,
    /** What the download says went wrong, already without any secret. */
    val errors: List<String>,
    /** It was stored before, and is read again. */
    val again: Boolean = false,
)

/**
 * A connection that was held, with nothing sent, because its secrets weren't given for [servers], which its strategy now
 * sends them to. A person is told them and agrees with [ImportRun.agree].
 */
class ServerAgreement(
    val connection: String,
    val strategy: String,
    val servers: Set<String>,
    val full: Boolean,
)
