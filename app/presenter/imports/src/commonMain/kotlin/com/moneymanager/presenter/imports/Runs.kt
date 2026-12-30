package com.moneymanager.presenter.imports

import com.moneymanager.apiimport.agree
import com.moneymanager.apiimport.prepareDownloads
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importdirectory.Adding
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.ImportRun
import com.moneymanager.importdirectory.Previewed
import com.moneymanager.importdirectory.Question
import com.moneymanager.importdirectory.Replaced
import com.moneymanager.importdirectory.ServerAgreement
import com.moneymanager.importdirectory.addUnasked
import com.moneymanager.importdirectory.answer
import com.moneymanager.importdirectory.confirm
import com.moneymanager.importdirectory.prepareFiles
import com.moneymanager.importdirectory.prepareFilesFor
import com.moneymanager.importdirectory.prepareFolderAgain
import com.moneymanager.importdirectory.prepareFolders
import com.moneymanager.importdirectory.prepareReadAgain
import com.moneymanager.importdirectory.preview
import com.moneymanager.importdirectory.previewOnCopy
import com.moneymanager.importdirectory.sourceKey
import com.moneymanager.importdirectory.without
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importer.requireSaved
import com.moneymanager.importer.undoRequest
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.SAVE_STALE
import com.moneymanager.query.HistoryQueries
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SourceQueries
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskScope
import com.moneymanager.tasks.step
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** How far what is being added has got. */
sealed interface RunState {
    /** What a page reads again for: how far a run has got changes nothing that is read, so its progress isn't part of it. */
    val readKey: Any get() = if (this is Working) what else this

    data object Idle : RunState

    /** It is being read or worked out. It goes on if the page is left, and can be stopped. */
    data class Working(
        val what: String,
        val stop: PageAction,
        /** What it is doing right now, and how far that is from 0 to 1, where known. */
        val detail: String = "",
        val done: Float? = null,
    ) : RunState

    /** A report: of what will be done, or of what was. */
    data class Shown(
        val view: ReportView,
    ) : RunState

    /** There is no report: nothing is new, or it couldn't be done. */
    data class Message(
        val says: String,
        val failed: Boolean = false,
    ) : RunState
}

/** What a person can add, remove or restore. */
class Outside(
    val vault: CredentialVault,
    val http: () -> HttpTransport,
    val scanner: (Device) -> FolderScanner,
)

private const val KEY = "sources"

/**
 * The one run of adding, removing or undoing at a time, which a person sees a report of and then saves as one change.
 * Reading and working out go on as a task, so the pages show what is saved meanwhile and nothing changes until it is
 * confirmed. All the answers to a report are kept until it is added or put aside.
 */
class Runs(
    private val ledger: Ledger,
    private val device: () -> Device,
    private val tasks: TaskManager,
    private val outside: Outside,
) : ReportAnswers {
    private val mutableState = MutableStateFlow<RunState>(RunState.Idle)
    val state: StateFlow<RunState> = mutableState.asStateFlow()

    private val saved = MutableStateFlow(emptyMap<Long, Long>())

    /** The change that the task [task] made, which the message that ends it leads to. Null if it saved nothing. */
    fun changeOf(task: Long): Long? = saved.value[task]

    private var run: ImportRun? = null
    private var adding: Adding? = null
    private var previewed: Previewed? = null
    private var change: Change? = null
    private var kind = ReportKind.ADDING
    private var reviewTitle: String? = null

    private var onlyWhatDiffers = false

    /** What was added without asking, and not yet shown. */
    private var unasked: Unasked? = null

    /** Whether files that take the place of others are kept beside them. Chosen at first if any payment would disappear. */
    private var keepBoth = true
    private var onlyNewRemoves = 0

    /** What a person has typed of each PDF and not yet added, by its source, so a report put aside doesn't lose it. */
    private val drafts = mutableMapOf<Long, Map<Int, List<String>>>()

    fun addFiles(files: List<SourceFile>) {
        if (files.isEmpty()) return
        gather("Reading ${count(files.size, "file")}") { run, scope -> run.prepareFiles(scope, files) }
    }

    /**
     * Looks through the folders of this device, and Google Drive's, for what is new; with [folders], through those only.
     * [again] has the paths of files that couldn't be read and are tried once more.
     */
    fun lookForNew(
        folders: Set<Long>? = null,
        again: Set<String> = emptySet(),
    ) {
        gather("Looking through folders") { run, scope ->
            val all = SetupQueries(ledger.database).folders()
            val chosen = all.filter { folders == null || it.id in folders }
            run.prepareFolders(scope, outside.scanner(device()), chosen, again)
        }
    }

    /** Fetches every file of [folder] again, and reads again what was read before. */
    fun downloadAgain(folder: Long) {
        gather("Downloading again", onlyWhatDiffers = true) { run, scope ->
            val entry = checkNotNull(SetupQueries(ledger.database).folders().firstOrNull { it.id == folder }) { "The folder is gone" }
            run.prepareFolderAgain(scope, outside.scanner(device()), entry)
        }
    }

    /** Reads the kept file [source] as [account]'s, which a person said it is for. */
    fun readFileFor(
        source: Long,
        account: String,
    ) {
        gather("Reading") { run, scope ->
            val database = ledger.database
            val found = checkNotNull(SourceQueries(database).overview(source)) { "The file is gone" }
            val bytes =
                checkNotNull(
                    SourceQueries(database).originalFile(source),
                ) { "The file isn't kept" }
            val chosen = AccountRecord(listOf(Fact(account)), emptyList())
            run.prepareFiles(scope, listOf(SourceFile(found.source.name, bytes, chosen)))
        }
    }

    /** As [readFileFor], for the files of [folder] at [paths], and with [directory] for all of that. */
    fun readFolderFor(
        folder: Long,
        paths: Set<String>,
        account: Pair<Long?, String>,
        directory: String?,
    ) {
        gather("Reading ${count(paths.size, "file")}") { run, scope ->
            val entry = checkNotNull(SetupQueries(ledger.database).folders().firstOrNull { it.id == folder }) { "The folder is gone" }
            run.prepareFilesFor(scope, outside.scanner(device()), entry, paths, account, directory)
        }
    }

    /**
     * Downloads what is new, or everything again; with [strategies], of the connections of those strategies only, and with
     * [connections], of those only. What is new and narrowed to neither is also looked for in the folders, so that one
     * action brings everything, wherever it is kept.
     */
    fun download(
        full: Boolean = false,
        strategies: Set<String> = emptySet(),
        connections: Set<String> = emptySet(),
    ) {
        gather("Downloading") { run, scope ->
            val everywhere = !full && strategies.isEmpty() && connections.isEmpty()
            val folders = if (everywhere) SetupQueries(ledger.database).folders() else emptyList()
            val found = folders.takeIf { it.isNotEmpty() }?.let { run.prepareFolders(scope, outside.scanner(device()), it) }
            val downloaded = run.prepareDownloads(scope, outside.vault, outside.http(), strategies, full, only = connections)
            if (found == null) downloaded else found + downloaded
        }
    }

    /** A report of what [make] would do, which is saved on confirming: such as adding a list of names. */
    fun review(make: suspend () -> Change) = review(null, make)

    /** Prepares an edit for review under [title]. */
    fun review(
        title: String?,
        make: suspend () -> Change,
    ) {
        work(title ?: "Working out what it does") {
            val preview = make()
            reset()
            change = preview
            reviewTitle = title
            kind = if (title == null) ReportKind.ADDING else ReportKind.EDITING
            mutableState.value = RunState.Shown(changeView(preview.report, saved = false))
        }
    }

    fun readAgain(sources: Set<SourceKey>) {
        gather("Reading again") { run, scope -> run.prepareReadAgain(scope, sources = sources) }
    }

    /** Reads the file [source] with the strategy a person chose for it. It can only read what its columns allow. */
    fun readAs(
        source: Long,
        strategy: String,
    ) = readChosen(source, strategy, drafts[source])

    /**
     * Reads the PDF [source] with [typed] as the text of those pages, counted from 0. With none typed, each page is read by
     * itself again.
     */
    fun type(
        source: Long,
        typed: Map<Int, List<String>>,
    ) {
        drafts[source] = typed
        readChosen(source, strategy = null, typed)
    }

    /** What was typed of [source] and not added, if anything. */
    fun typedDraft(source: Long): Map<Int, List<String>>? = drafts[source]?.takeIf { it.isNotEmpty() }

    private fun readChosen(
        source: Long,
        strategy: String?,
        typed: Map<Int, List<String>>?,
    ) {
        var key: SourceKey? = null
        gather("Reading", replaces = { key }) { run, scope ->
            val found = checkNotNull(SourceQueries(ledger.database).overview(source)) { "The file is gone" }
            key = found.source.key
            run.prepareReadAgain(scope, sources = setOf(found.source.key), readAs = strategy, typed = typed)
        }
    }

    /** Leaves out a file that isn't added: it is no longer waiting, and is under "Removed". */
    fun leaveOutFile(source: SourceKey) {
        work("Leaving it out") {
            ledger.applyOnly(ImportRequest(time = stamp(), sourceChanges = mapOf(source to SourceChange.REMOVE)))
            val run = run
            val current = adding
            if (run != null && current != null) {
                val rest = current.without(source)
                adding = rest
                shown(run, rest)
            } else {
                reset()
                mutableState.value = RunState.Message("It is left out. It is under Removed, and can be restored.")
            }
        }
    }

    fun remove(sources: Set<SourceKey>) {
        val kind = if (sources.size == 1) ReportKind.REMOVING else ReportKind.REMOVING_SEVERAL
        changeSources(sources, SourceChange.REMOVE, kind)
    }

    fun restore(sources: Set<SourceKey>) {
        val kind = if (sources.size == 1) ReportKind.RESTORING else ReportKind.RESTORING_SEVERAL
        changeSources(sources, SourceChange.RESTORE, kind)
    }

    /** Erases a removed source, which can't be undone: a person has agreed to it. */
    fun erase(source: SourceKey) {
        work("Erasing") {
            ledger.applyOnly(ImportRequest(time = stamp(), sourceChanges = mapOf(source to SourceChange.ERASE)))
            reset()
            mutableState.value = RunState.Message("It is erased")
        }
    }

    /** Puts aside what wasn't added. What had arrived is kept. */
    fun dismiss() {
        reset()
        mutableState.value = RunState.Idle
    }

    override fun chooseAccount(
        question: Question,
        account: String,
    ) = answered { run, adding -> run.answer(adding, question, AccountRecord(listOf(Fact(account)), emptyList())) }

    override fun chooseStrategy(
        question: Question,
        strategy: String,
    ) = answered { run, adding -> run.answer(adding, question, strategy = strategy) }

    override fun leaveOut(question: Question) = answered { _, adding -> adding.leavingOut(question) }

    override fun same(
        first: Long,
        second: Long,
        yes: Boolean,
    ) = answered { _, adding ->
        val edit =
            if (yes) {
                Edit.Merge(first, second)
            } else {
                Edit.NotSame(first, second)
            }
        adding.changing(listOf(edit))
    }

    override fun agree(agreement: ServerAgreement) {
        val run = run ?: return
        val current = adding ?: return
        work("Downloading from ${agreement.connection}") { scope ->
            val next = addUnasked(run, run.agree(scope, current, agreement, outside.vault, outside.http()))
            adding = next
            shown(run, next, scope)
        }
    }

    private fun answered(how: suspend (ImportRun, Adding) -> Adding) {
        val run = run ?: return
        val current = adding ?: return
        work("Working out what it does") {
            val next = how(run, current)
            adding = next
            shown(run, next)
        }
    }

    private fun gather(
        what: String,
        /** The file that what is read takes the place of in the open report, if it is there. */
        replaces: () -> SourceKey? = { null },
        /** Says that nothing is new, rather than show a report, when no payment would differ. */
        onlyWhatDiffers: Boolean = false,
        read: suspend (ImportRun, TaskScope) -> Adding,
    ) = work(what) { scope ->
        // Any number are added together, so what comes while a report is open goes into it.
        val open = run.takeIf { adding != null && kind == ReportKind.ADDING }
        val current = open ?: ImportRun.start(ledger, device())
        val found = read(current, scope)
        val before = if (open != null) adding?.let { old -> replaces()?.let { old.without(it) } ?: old } else null
        unasked = null
        val all = addUnasked(current, if (before == null) found else before + found)
        run = current
        adding = all
        change = null
        kind = ReportKind.ADDING
        keepBoth = true
        this.onlyWhatDiffers = onlyWhatDiffers && open == null
        shown(current, all, scope)
    }

    private suspend fun addUnasked(
        run: ImportRun,
        all: Adding,
    ): Adding {
        val before = latestChange()
        return run.addUnasked(all) { previewed, report ->
            unasked = Unasked(previewed, report, latestChange().takeIf { it > before })
        }
    }

    private suspend fun shown(
        run: ImportRun,
        all: Adding,
        scope: TaskScope? = null,
    ) {
        scope?.report("Working out what it does")
        var replaced = run.preview(all, Replaced.REMOVE_OLD)
        onlyNewRemoves =
            replaced.report
                ?.transactionsRemoved
                ?.size ?: 0
        if (keepBoth && onlyNewRemoves > 0 && all.replacesFiles()) {
            replaced = run.preview(all, Replaced.KEEP_BOTH)
        }
        previewed = replaced
        val report = replaced.report
        val differs = report?.changed == true && !(onlyWhatDiffers && report.samePayments())
        if (!differs && replaced.adding.questions.isEmpty() && replaced.notes.isEmpty()) {
            val added = unasked
            val done = added?.let { view(it.shown, saved = it.report to it.change) }
            reset()
            mutableState.value = done?.let(RunState::Shown) ?: RunState.Message("Nothing is new")
            return
        }
        val laidOut = step("Laying out the report") { view(replaced, saved = null) }
        mutableState.value = RunState.Shown(laidOut)
    }

    private fun changeSources(
        sources: Set<SourceKey>,
        action: SourceChange,
        of: ReportKind,
    ) = work("Working out what it does") {
        val preview = ledger.previewOnCopy(ImportRequest(time = stamp(), sourceChanges = sources.associateWith { action }))
        reset()
        change = preview
        kind = of
        mutableState.value = RunState.Shown(changeView(preview.report, saved = false))
    }

    private fun confirm() {
        work("Saving") {
            val before = latestChange()
            val toAdd = previewed
            val report =
                if (toAdd != null) {
                    run?.confirm(toAdd)
                } else {
                    change?.confirm()
                }
            when (report?.status) {
                RequestStatus.STALE -> {
                    val again = run
                    val current = adding
                    if (toAdd != null && again != null && current != null) {
                        shown(again, current)
                    } else {
                        reset()
                        mutableState.value = RunState.Message(SAVE_STALE, failed = true)
                    }
                }

                RequestStatus.SAVED -> {
                    val saved = latestChange().takeIf { id -> id > before }
                    val done =
                        if (toAdd != null) {
                            view(toAdd, saved = report to saved)
                        } else {
                            changeView(report, saved = true, change = saved)
                        }
                    reset()
                    drafts.clear()
                    mutableState.value = RunState.Shown(done)
                }

                else -> {
                    val problems = report?.problems.orEmpty()
                    reset()
                    mutableState.value =
                        RunState.Message(problems.joinToString(" ").ifEmpty { "Nothing was saved" }, failed = problems.isNotEmpty())
                }
            }
        }
    }

    private fun undo(changeId: Long) {
        work("Undoing") {
            val preview = ledger.previewOnCopy(ledger.database.undoRequest(changeId, stamp()))
            val report = preview.confirm()
            mutableState.value =
                if (report.status == RequestStatus.SAVED) {
                    RunState.Shown(changeView(report, saved = true, kind = ReportKind.UNDOING))
                } else {
                    RunState.Message(report.problems.joinToString(" ").ifEmpty { "It couldn't be undone" }, failed = true)
                }
        }
    }

    private suspend fun latestChange(): Long =
        HistoryQueries(ledger.database)
            .changes(1)
            .firstOrNull()
            ?.id ?: 0

    /** [saved] is what confirming reported, and the change it made. */
    private suspend fun view(
        shown: Previewed,
        saved: Pair<ImportReport, Long?>?,
    ): ReportView {
        val replaces = saved == null && shown.adding.replacesFiles()
        val only =
            if (replaces && keepBoth && onlyNewRemoves > 0) {
                listOf(
                    ReportSection(
                        "replaced",
                        "A file was replaced",
                        listOf(
                            ReportRow(
                                "${count(onlyNewRemoves, "payment")} only in the old one. Both are kept.",
                                actions = listOf(PageAction("Use only the new one", writes = true) { onlyTheNew() }),
                            ),
                        ),
                        standsOut = true,
                    ),
                )
            } else {
                emptyList()
            }
        val report = saved?.first ?: shown.report
        val context = reportContext(ledger.database)
        val kept =
            shown.adding.questions
                .mapNotNull { question -> context.sourceIds[question.sourceKey()]?.let { question to it } }
                .toMap()
        return reportView(
            ReportKind.ADDING,
            report,
            saved = saved != null,
            questions = shown.adding.questions,
            notes = shown.notes,
            context = context.copy(questionSources = kept),
            answers = this,
            extra = only,
            quiet = if (saved == null) unaskedSections() else emptyList(),
            toAgree = shown.adding.toAgree,
            confirm =
                if (saved == null && shown.report != null) {
                    PageAction(ReportKind.ADDING.confirm, writes = true) { confirm() }
                } else {
                    null
                },
            dismiss = PageAction(if (saved == null) "Not now" else "Close") { dismiss() },
            undo = saved?.second?.let { id -> PageAction("Undo", writes = true) { undo(id) } },
        )
    }

    private fun unaskedSections(): List<ReportSection> {
        val added = unasked ?: return emptyList()
        val payments =
            added.report.transactionsMade.size
                .takeIf { it > 0 } ?: return emptyList()
        return listOf(
            ReportSection(
                "unasked",
                "Added without asking",
                listOf(ReportRow("${count(payments, "payment")} added without asking. History has it, to undo.")),
            ),
        )
    }

    private fun onlyTheNew() {
        val run = run ?: return
        val current = adding ?: return
        keepBoth = false
        work("Working out what it does") { shown(run, current) }
    }

    private suspend fun changeView(
        report: ImportReport,
        saved: Boolean,
        change: Long? = null,
        kind: ReportKind = this.kind,
    ): ReportView =
        reportView(
            kind,
            report,
            saved,
            context = reportContext(ledger.database),
            confirm =
                if (!saved && report.status == RequestStatus.READY) {
                    PageAction(kind.confirm, writes = true) { confirm() }
                } else {
                    null
                },
            dismiss = PageAction(if (saved) "Close" else "Not now") { dismiss() },
            undo = change?.takeIf { saved }?.let { id -> PageAction("Undo", writes = true) { undo(id) } },
        ).let { view -> reviewTitle?.let { title -> view.copy(subtitle = title) } ?: view }

    private fun reset() {
        run = null
        adding = null
        previewed = null
        change = null
        reviewTitle = null
        keepBoth = true
        unasked = null
    }

    private fun stamp() = ChangeStamp(Clock.System.now(), device())

    /** Keeps what the pages show of the run at what task [id] says, or a task it started that is running. */
    private suspend fun follow(id: Long) {
        tasks.tasks.collect { all ->
            val task = all.firstOrNull { it.id == id } ?: return@collect
            val child = all.lastOrNull { it.parentId == id && it.isRunning }
            val detail = child?.let { "${it.title}: ${it.progress.detail}" } ?: task.progress.detail
            val done = child?.progress?.fraction ?: task.progress.fraction
            mutableState.update { (it as? RunState.Working)?.copy(detail = detail, done = done) ?: it }
        }
    }

    /** Does [block] as a task, unless one is going on. Stopping it leaves what was there before. */
    private fun work(
        what: String,
        block: suspend (TaskScope) -> Unit,
    ) {
        if (mutableState.value is RunState.Working) return
        // A task that has said what came of it may not quite be over, and keeps its key until it is.
        // Several can be on their way out at once, when one is started as soon as the last has answered.
        val key = generateSequence(KEY) { "$it, next" }.first { !tasks.isRunning(it) }
        val before = mutableState.value
        var id: Long? = null
        mutableState.value = RunState.Working(what, PageAction("Stop") { id?.let(tasks::cancel) })
        id =
            tasks.start(key, what, what) {
                val watching = launch { follow(taskId) }
                try {
                    val latest = latestChange()
                    block(this)
                    watching.cancel()
                    val now = latestChange()
                    if (now > latest) saved.update { it + (taskId to now) }
                } catch (expected: Exception) {
                    mutableState.value =
                        if (expected is CancellationException) {
                            before.takeUnless { state -> state is RunState.Working } ?: RunState.Idle
                        } else {
                            RunState.Message(expected.message ?: expected.toString(), failed = true)
                        }
                    throw expected
                } finally {
                    watching.cancel()
                }
                "Done"
            }
        val started = id
        // The task may already have said what came of it, which this must not write over.
        mutableState.update { state ->
            (state as? RunState.Working)?.copy(stop = PageAction("Stop") { started?.let(tasks::cancel) }) ?: state
        }
    }
}

private fun ImportReport.samePayments(): Boolean =
    transactionsMade.isEmpty() && transactionsChanged.isEmpty() && transactionsRemoved.isEmpty() && decisionsForReview.isEmpty()

private class Unasked(
    val shown: Previewed,
    val report: ImportReport,
    val change: Long?,
)

private suspend fun Ledger.applyOnly(request: ImportRequest) {
    previewOnCopy(request).confirm().requireSaved()
}
