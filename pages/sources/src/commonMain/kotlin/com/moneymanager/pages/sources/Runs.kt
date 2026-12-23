package com.moneymanager.pages.sources

import com.moneymanager.core.db.Ledger
import com.moneymanager.core.engine.Edit
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.SourceChange
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.engine.undoRequest
import com.moneymanager.core.imports.Adding
import com.moneymanager.core.imports.Change
import com.moneymanager.core.imports.ImportRun
import com.moneymanager.core.imports.Previewed
import com.moneymanager.core.imports.Question
import com.moneymanager.core.imports.Replaced
import com.moneymanager.core.imports.addUnasked
import com.moneymanager.core.imports.answer
import com.moneymanager.core.imports.confirm
import com.moneymanager.core.imports.prepareDownloads
import com.moneymanager.core.imports.prepareFiles
import com.moneymanager.core.imports.prepareFolders
import com.moneymanager.core.imports.prepareReadAgain
import com.moneymanager.core.imports.preview
import com.moneymanager.core.imports.previewOnCopy
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.HistoryQueries
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceQueries
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock

/** How far what is being added has got. */
sealed interface RunState {
    data object Idle : RunState

    /** It is being read or worked out. It goes on if the page is left, and can be stopped. */
    data class Working(
        val what: String,
        val stop: PageAction,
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

    private var run: ImportRun? = null
    private var adding: Adding? = null
    private var previewed: Previewed? = null
    private var change: Change? = null
    private var kind = ReportKind.ADDING

    /** Whether files that take the place of others are kept beside them. Chosen at first if any payment would disappear. */
    private var keepBoth = true
    private var onlyNewRemoves = 0

    fun addFiles(files: List<SourceFile>) {
        if (files.isEmpty()) return
        gather("Reading ${count(files.size, "file")}") { run, scope -> run.prepareFiles(scope, files) }
    }

    /** Looks through the folders of this device, and Google Drive's, for what is new. */
    fun lookForNew() {
        gather("Looking through folders") { run, scope ->
            run.prepareFolders(scope, outside.scanner(device()), SetupQueries(ledger.database).folders())
        }
    }

    fun download(full: Boolean = false) {
        gather("Downloading") { run, scope -> run.prepareDownloads(scope, outside.vault, outside.http(), emptySet(), full) }
    }

    fun readAgain(sources: Set<SourceKey>) {
        gather("Reading again") { run, scope -> run.prepareReadAgain(scope, sources = sources) }
    }

    fun remove(source: SourceKey) = changeSource(source, SourceChange.REMOVE, ReportKind.REMOVING)

    fun restore(source: SourceKey) = changeSource(source, SourceChange.RESTORE, ReportKind.RESTORING)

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
        read: suspend (ImportRun, TaskScope) -> Adding,
    ) = work(what) { scope ->
        // Any number are added together, so what comes while a report is open goes into it.
        val open = run.takeIf { adding != null && kind == ReportKind.ADDING }
        val current = open ?: ImportRun.start(ledger, device())
        val found = read(current, scope)
        val before = if (open != null) adding else null
        val all = current.addUnasked(if (before == null) found else before + found)
        run = current
        adding = all
        change = null
        kind = ReportKind.ADDING
        keepBoth = true
        shown(current, all, scope)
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
        if (report?.changed != true && replaced.adding.questions.isEmpty() && replaced.notes.isEmpty()) {
            reset()
            mutableState.value = RunState.Message("Nothing is new")
            return
        }
        mutableState.value = RunState.Shown(view(replaced, saved = null))
    }

    private fun changeSource(
        source: SourceKey,
        action: SourceChange,
        of: ReportKind,
    ) = work("Working out what it does") {
        val preview = ledger.previewOnCopy(ImportRequest(time = stamp(), sourceChanges = mapOf(source to action)))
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
                        mutableState.value = RunState.Message("Something was saved meanwhile. Try again", failed = true)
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

    private suspend fun context(): ReportContext {
        val database = ledger.database
        val accounts = AccountQueries(database).snapshot().accounts
        val assets = SetupQueries(database).assets()
        return ReportContext(
            decimals =
                assets
                    .flatMap { asset ->
                        asset.decimals?.let { listOf(asset.symbol to it.toInt(), asset.name to it.toInt()) }.orEmpty()
                    }.toMap(),
            codes = assets.associate { it.id to it.symbol },
            accounts =
                accounts
                    .filter { it.own }
                    .mapNotNull { entry ->
                        (entry.account.key as? AccountKey.Linked)?.let { it.id to entry.account.name }
                    }.sortedBy { it.second.lowercase() },
            accountNames =
                accounts
                    .mapNotNull { entry ->
                        (entry.account.key as? AccountKey.Linked)?.let { it.id to entry.account.name }
                    }.toMap(),
            sourceIds =
                SourceQueries(database)
                    .listing()
                    .sources
                    .associate { it.key to it.id },
        )
    }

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
                                actions = listOf(PageAction("Use only the new one") { onlyTheNew() }),
                            ),
                        ),
                        standsOut = true,
                    ),
                )
            } else {
                emptyList()
            }
        val report = saved?.first ?: shown.report
        return reportView(
            ReportKind.ADDING,
            report,
            saved = saved != null,
            questions = shown.adding.questions,
            notes = shown.notes,
            context = context(),
            answers = this,
            extra = only,
            confirm =
                if (saved == null && shown.report != null) {
                    PageAction(ReportKind.ADDING.confirm) { confirm() }
                } else {
                    null
                },
            dismiss = PageAction(if (saved == null) "Not now" else "Close") { dismiss() },
            undo = saved?.second?.let { id -> PageAction("Undo") { undo(id) } },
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
            context = context(),
            confirm =
                if (!saved && report.status == RequestStatus.READY) {
                    PageAction(kind.confirm) { confirm() }
                } else {
                    null
                },
            dismiss = PageAction(if (saved) "Close" else "Not now") { dismiss() },
            undo = change?.takeIf { saved }?.let { id -> PageAction("Undo") { undo(id) } },
        )

    private fun reset() {
        run = null
        adding = null
        previewed = null
        change = null
        keepBoth = true
    }

    private fun stamp() = ChangeStamp(Clock.System.now(), device())

    /** Does [block] as a task, unless one is going on. Stopping it leaves what was there before. */
    private fun work(
        what: String,
        block: suspend (TaskScope) -> Unit,
    ) {
        if (mutableState.value is RunState.Working) return
        // A task that has said what came of it may not quite be over, and keeps its key until it is.
        val key = if (tasks.isRunning(KEY)) "$KEY, next" else KEY
        val before = mutableState.value
        var id: Long? = null
        mutableState.value = RunState.Working(what, PageAction("Stop") { id?.let(tasks::cancel) })
        id =
            tasks.start(key, what, what) {
                try {
                    block(this)
                } catch (expected: Exception) {
                    mutableState.value =
                        if (expected is CancellationException) {
                            before.takeUnless { state -> state is RunState.Working } ?: RunState.Idle
                        } else {
                            RunState.Message(expected.message ?: expected.toString(), failed = true)
                        }
                    throw expected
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

private suspend fun Ledger.applyOnly(request: ImportRequest) {
    previewOnCopy(request).confirm().requireSaved()
}
