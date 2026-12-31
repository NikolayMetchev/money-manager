package com.moneymanager.presenter.strategy

import com.moneymanager.apiimporter.DownloadFile
import com.moneymanager.apiimporter.OpenedDownload
import com.moneymanager.apiimporter.ServerTry
import com.moneymanager.csvimporter.OpenedFile
import com.moneymanager.csvimporter.Problem
import com.moneymanager.csvimporter.Sample
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyException
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.compareReadings
import com.moneymanager.csvimporter.problems
import com.moneymanager.csvimporter.recognise
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.presenter.parts.counted
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ROWS_PER_STEP = 500
private const val UNDO_STEPS = 100

/**
 * One strategy being edited: a draft, what it makes of a sample, and how that differs from what the saved one makes.
 * Nothing is stored until [save]. The draft stays while the person is elsewhere, until [discard].
 *
 * Its functions are called from one thread. The sample is read on [dispatcher], a newer draft stopping the older reading.
 */
class EditorSession(
    private val pages: EditorPages,
    private val name: String,
    private val firstSample: Long?,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Start with the draft also allowing the sample's new columns. */
    private val allowColumns: Boolean = false,
) {
    private val mutable = MutableStateFlow(EditorState(name))
    val state: StateFlow<EditorState> = mutable.asStateFlow()

    // How the sample is read with a draft: a file, or kept responses.
    private var tried: (suspend (Strategy, (Int, Int) -> Unit) -> Sample)? = null

    /** A try of the server, whose answers become the sample. */
    val server = ServerTrying(pages, scope, mutable, ::answered)

    /** What the draft does to every file that was read, and to the database. */
    val checking = FileChecking(pages, scope, mutable, dispatcher)

    /** The file that is tried, if the sample is a file. */
    var sampleFile: SourceFile? = null
        private set

    /** What the sample is, for the report of adding it. Null for what can't be added, such as a try of the server. */
    var added: AddedSample? = null
        private set

    // What the saved strategy makes of the sample, kept until either changes.
    private var savedSample: Sample? = null
    private var reading: Job? = null
    private val undone = ArrayDeque<Strategy>()
    private val redone = ArrayDeque<Strategy>()

    init {
        load()
    }

    private fun load() {
        scope.launch {
            val opened = pages.open(name, firstSample, allowColumns)
            val strategy = opened?.draft ?: opened?.strategy
            val kept = pages.drafts.of(name)?.takeIf { opened?.strategy != null && it != strategy }
            // With the strategy, so that no try of the server can be started before they are there.
            val connections = if (strategy?.api != null) pages.connections(name) else null
            mutable.update {
                it.copy(
                    loaded = true,
                    connections = connections ?: it.connections,
                    draft = strategy,
                    list = if (strategy?.api != null) RuleList.Request(0) else RuleList.Records,
                    saved = opened?.strategy.takeUnless { opened?.new == true },
                    new = opened?.new == true,
                    notes = opened?.notes.orEmpty(),
                    problems = strategy?.takeIf { opened?.new == true || opened?.draft != null }?.problems().orEmpty(),
                    builtIn = opened?.builtIn == true,
                    samples = opened?.samples.orEmpty(),
                    text = opened?.text.takeIf { strategy == null },
                    textProblems = opened?.problems.orEmpty().map { said -> Problem("", said) },
                    kept = kept,
                    ownCopy = opened?.ownCopy == true,
                    changedBuiltIn = opened?.changedBuiltIn == true,
                )
            }
            val offered = opened?.offered
            if (offered != null) {
                chooseFile(offered.name, offered.bytes)
            } else {
                opened?.samples?.firstOrNull()?.let { choose(it) }
            }
        }
    }

    /** Puts away what was said of how the draft was made. */
    fun dismissNotes() = mutable.update { it.copy(notes = emptyList()) }

    /** Tries the strategy on a file of the database. */
    fun choose(sample: SampleChoice) {
        mutable.update { it.copy(sample = sample.name, row = null) }
        scope.launch {
            val download = pages.download(sample)
            if (download != null) {
                openDownload(download, AddedSample.KeptDownload(sample.source))
            } else {
                open(pages.file(sample), sample.name)
            }
        }
    }

    /** Tries it on a file of the computer, without adding it. */
    fun chooseFile(
        name: String,
        bytes: ByteArray,
    ) {
        mutable.update { it.copy(sample = name, row = null) }
        scope.launch {
            if (state.value.draft?.api != null) {
                val content = DownloadFile.read(bytes.decodeToString())
                if (content == null) {
                    fail("$name isn't a download file")
                } else {
                    openDownload(OpenedDownload(DownloadFile.exchanges(content)), AddedSample.DownloadedFile(content))
                }
                return@launch
            }
            val opened =
                try {
                    OpenedFile(SourceFile(name, bytes))
                } catch (refusal: IllegalArgumentException) {
                    fail(refusal.message ?: "$name can't be read")
                    return@launch
                }
            open(opened, name)
        }
    }

    private suspend fun open(
        opened: OpenedFile?,
        name: String,
    ) {
        if (opened == null) {
            fail("$name isn't kept, so it can't be tried")
            return
        }

        tried = { strategy, onRow ->
            val account = opened.file.account ?: typedAccount(state.value.account) ?: SAMPLE_ACCOUNT
            opened.sample(strategy, account, onRow)
        }
        sampleFile = opened.file
        added = AddedSample.File(opened.file)
        savedSample = null
        val tables =
            try {
                if (opened.kind == FileKind.SQLITE) withContext(dispatcher) { opened.databaseTables(TABLE_ROWS) } else emptyList()
            } catch (_: IllegalArgumentException) {
                emptyList()
            } catch (_: UnsupportedOperationException) {
                emptyList()
            }
        val others =
            try {
                if (opened.kind == FileKind.PDF || opened.kind == FileKind.SQLITE) {
                    emptyList()
                } else {
                    val strategies = pages.others(this.name)
                    withContext(dispatcher) {
                        opened
                            .sheets()
                            .flatMap { recognise(strategies, it) }
                            .map { it.name }
                            .distinct()
                    }
                }
            } catch (_: IllegalArgumentException) {
                // Trying it says why it can't be read.
                emptyList()
            }
        mutable.update {
            it.copy(
                otherFits = others,
                reading = null,
                changes = null,
                fits = null,
                addable = true,
                asksAccount = opened.file.account == null,
                tables = tables,
            )
        }
        read()
    }

    private fun openDownload(
        download: OpenedDownload,
        adding: AddedSample? = null,
    ) {
        tried = { strategy, _ -> download.sample(strategy) }
        added = adding
        sampleFile = null
        savedSample = null
        mutable.update {
            it.copy(
                otherFits = emptyList(),
                reading = null,
                changes = null,
                fits = null,
                addable = adding != null,
                asksAccount = false,
                tables = emptyList(),
            )
        }
        read()
    }

    /** What a try of the server was answered becomes the sample. */
    private fun answered(result: ServerTry) {
        if (result.exchanges.isEmpty()) return
        mutable.update { it.copy(sample = "A try of the server", row = null) }
        scope.launch { openDownload(OpenedDownload(result.exchanges)) }
    }

    private fun fail(reason: String) {
        tried = null
        sampleFile = null
        added = null
        mutable.update {
            it.copy(
                sampleProblem = reason,
                reading = null,
                changes = null,
                fits = null,
                otherFits = emptyList(),
                addable = false,
                asksAccount = false,
            )
        }
    }

    private fun read() {
        val sampled = tried ?: return
        val draft = state.value.draft ?: return
        // Something half typed: what could last be tried stays.
        if (!state.value.rowsToRead(draft)) return
        val saved = state.value.saved ?: draft
        val previous = reading
        reading =
            scope.launch {
                previous?.cancelAndJoin()
                val job = coroutineContext.job
                mutable.update { it.copy(readingRows = 0, readingOf = null, sampleProblem = null) }
                try {
                    val [sample, view, changes] =
                        withContext(dispatcher) {
                            val sample =
                                sampled(draft) { done, of ->
                                    if (done % ROWS_PER_STEP == 0) {
                                        // A reading that was stopped must not say that it goes on.
                                        mutable.update { if (job.isActive) it.copy(readingRows = done, readingOf = of) else it }
                                    }
                                }
                            val before =
                                savedSample ?: (if (saved == draft) sample else sampled(saved) { _, _ -> }).also { savedSample = it }
                            val rows = sample.sheets.flatMap { it.cells.keys }
                            Triple(
                                sample,
                                sample.view(if (draft.api != null) "item" else "row"),
                                ChangesView(compareReadings(before.output, sample.output, rows)),
                            )
                        }
                    mutable.update {
                        it.copy(
                            reading = view,
                            readOf = draft,
                            changes = changes,
                            fits = sample.fits,
                            readingRows = null,
                            unnamed = sample.unnamed,
                        )
                    }
                } catch (refusal: IllegalArgumentException) {
                    stopReading(refusal.message)
                } catch (refusal: UnsupportedOperationException) {
                    stopReading(refusal.message)
                }
            }
    }

    private fun stopReading(reason: String?) {
        mutable.update {
            it.copy(sampleProblem = reason ?: "The file can't be read", reading = null, changes = null, readingRows = null)
        }
    }

    /** Stops a reading that takes too long. What was read last stays. */
    fun stopReading() {
        val rows = state.value.readingRows ?: return
        reading?.cancel()
        val said = "Stopped after ${counted(rows)} rows. Any change reads it again."
        mutable.update { it.copy(readingRows = null, sampleProblem = said) }
    }

    /** Tries the sample, which says no account, as one of the account called [name]. */
    fun tryAccount(name: String) {
        if (name == state.value.account) return
        mutable.update { it.copy(account = name, wouldAdd = null, notice = null) }
        savedSample = null
        read()
    }

    /** Changes the draft, which can be undone. */
    fun change(edit: (Strategy) -> Strategy) {
        val draft = state.value.draft ?: return
        val changed = edit(draft)
        if (changed != draft) put(changed, remember = draft)
    }

    private fun put(
        draft: Strategy,
        remember: Strategy?,
    ) {
        if (remember != null) {
            undone.addLast(remember)
            if (undone.size > UNDO_STEPS) undone.removeFirst()
            redone.clear()
        }
        mutable.update {
            it.copy(
                draft = draft,
                problems = draft.problems(),
                canUndo = undone.isNotEmpty(),
                canRedo = redone.isNotEmpty(),
                notice = null,
                wouldAdd = null,
                readAgain = emptyList(),
            )
        }
        checking.closeAll()
        if (draft == state.value.saved) pages.drafts.drop(name) else pages.drafts.keep(name, draft)
        read()
    }

    /** Takes the draft that was kept, which can be undone. */
    fun useKept() {
        val kept = state.value.kept ?: return
        mutable.update { it.copy(kept = null) }
        change { kept }
    }

    fun throwAwayKept() {
        pages.drafts.drop(name)
        mutable.update { it.copy(kept = null) }
    }

    fun undo() {
        val draft = state.value.draft ?: return
        val before = undone.removeLastOrNull() ?: return
        redone.addLast(draft)
        putBack(before)
    }

    fun redo() {
        val draft = state.value.draft ?: return
        val after = redone.removeLastOrNull() ?: return
        undone.addLast(draft)
        putBack(after)
    }

    private fun putBack(draft: Strategy) {
        mutable.update { it.copy(text = it.text?.let { StrategyJson.write(draft) }, textProblems = emptyList()) }
        put(draft, remember = null)
    }

    /** Shows the strategy as its file, or the form again. Text that isn't a strategy stays, and the form waits. */
    fun asText(shown: Boolean) {
        val current = state.value
        if (shown) {
            val draft = current.draft ?: return
            mutable.update { it.copy(text = StrategyJson.write(draft), textProblems = emptyList()) }
        } else if (current.textProblems.isEmpty()) {
            mutable.update { it.copy(text = null) }
        }
    }

    fun typeText(text: String) {
        mutable.update { it.copy(text = text, notice = null) }
        val parsed =
            try {
                StrategyJson.parse(text)
            } catch (broken: StrategyException) {
                mutable.update { it.copy(textProblems = broken.found) }
                return
            }
        mutable.update { it.copy(textProblems = emptyList()) }
        val draft = state.value.draft
        if (parsed != draft) put(parsed, remember = draft)
    }

    /** Shows the items and rules of the request at [index]. */
    fun chooseRequest(index: Int) = mutable.update { it.copy(request = index, list = RuleList.Request(index), rule = null, row = null) }

    fun filter(filter: RowFilter) = mutable.update { it.copy(filter = filter) }

    fun chooseRow(row: SourceRow) = mutable.update { it.copy(row = row) }

    fun chooseRule(
        list: RuleList,
        rule: Int?,
    ) = mutable.update { it.copy(list = list, rule = rule) }

    /**
     * Saves the draft in place of the strategy of its name, and then calls [onSaved]. One that someone else saved meanwhile
     * is asked about first, unless [overwrite].
     */
    fun save(
        overwrite: Boolean = false,
        onSaved: () -> Unit = {},
    ) {
        val current = state.value
        val draft = current.draft ?: return
        if (!current.canSave) return
        scope.launch {
            if (!overwrite) {
                val elsewhere = pages.savedElsewhere(name, current.saved, draft)
                if (elsewhere != null) {
                    mutable.update { it.copy(elsewhere = elsewhere) }
                    return@launch
                }
            }
            try {
                pages.save(draft)
            } catch (refusal: IllegalArgumentException) {
                mutable.update { it.copy(notice = refusal.message ?: "It couldn't be saved") }
                return@launch
            }
            pages.drafts.drop(name)
            savedSample = null
            val changedBuiltIn = pages.differsFromBuiltIn(name)
            val read = pages.readWith(draft.name)
            mutable.update {
                it.copy(
                    saved = draft,
                    new = false,
                    builtIn = false,
                    notice = "Saved",
                    elsewhere = null,
                    ownCopy = true,
                    changedBuiltIn = changedBuiltIn,
                    readAgain = read,
                )
            }
            read()
            onSaved()
        }
    }

    /** Takes the strategy that someone else saved, in place of the draft. */
    fun takeTheirs() {
        val theirs = state.value.elsewhere?.theirs ?: return
        mutable.update { it.copy(elsewhere = null, saved = theirs, text = null, textProblems = emptyList()) }
        savedSample = null
        undone.clear()
        redone.clear()
        put(theirs, remember = null)
    }

    fun notElsewhere() = mutable.update { it.copy(elsewhere = null) }

    /** Gives the stored strategy another name, and then calls [onRenamed] with it. */
    fun rename(
        newName: String,
        onRenamed: (String) -> Unit,
    ) {
        scope.launch {
            try {
                pages.rename(name, newName)
            } catch (refusal: IllegalArgumentException) {
                mutable.update { it.copy(notice = refusal.message) }
                return@launch
            }
            pages.drafts.drop(name)
            onRenamed(newName.trim())
        }
    }

    /** Takes the built-in strategy again, and shows it. */
    fun backToBuiltIn() {
        scope.launch {
            pages.backToBuiltIn(name)
            pages.drafts.drop(name)
            savedSample = null
            undone.clear()
            redone.clear()
            mutable.value = EditorState(name)
            load()
        }
    }

    /** Reads every file that was read with the strategy again, which the report before it shows. */
    fun readAgain(run: (Set<SourceKey>) -> Unit) {
        scope.launch {
            val keys = pages.keys(state.value.readAgain)
            mutable.update { it.copy(readAgain = emptyList()) }
            run(keys)
        }
    }

    /** Saves the draft as another strategy, under [newName], and leaves this one as it was saved. */
    fun saveCopy(
        newName: String,
        onSaved: (String) -> Unit,
    ) {
        val current = state.value
        val draft = current.draft ?: return
        if (current.toFix > 0 || newName.isBlank()) return
        scope.launch {
            if (pages.isTaken(newName)) {
                mutable.update { it.copy(notice = "There is a strategy called ${newName.trim()} already") }
                return@launch
            }
            pages.save(draft.copy(name = newName.trim()))
            onSaved(newName.trim())
        }
    }

    /** Throws the draft away. */
    fun discard() {
        val saved = state.value.saved ?: return
        undone.clear()
        redone.clear()
        mutable.update { it.copy(text = null, textProblems = emptyList(), kept = null) }
        put(saved, remember = null)
    }
}

internal val SAMPLE_ACCOUNT = AccountRecord(listOf(Fact("The chosen account")), emptyList())

internal fun typedAccount(name: String): AccountRecord? =
    name.trim().takeIf { it.isNotEmpty() }?.let { AccountRecord(listOf(Fact(it)), emptyList()) }

private const val TABLE_ROWS = 5
