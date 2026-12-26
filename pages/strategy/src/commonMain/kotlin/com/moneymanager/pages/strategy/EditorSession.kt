package com.moneymanager.pages.strategy

import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.strategy.DownloadFile
import com.moneymanager.core.strategy.FileKind
import com.moneymanager.core.strategy.OpenedDownload
import com.moneymanager.core.strategy.OpenedFile
import com.moneymanager.core.strategy.Problem
import com.moneymanager.core.strategy.Sample
import com.moneymanager.core.strategy.ServerTry
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyException
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.compareReadings
import com.moneymanager.core.strategy.problems
import com.moneymanager.core.strategy.recognise
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    private var tried: (suspend (Strategy, (Int) -> Unit) -> Sample)? = null

    /** A try of the server, whose answers become the sample. */
    val server = ServerTrying(pages, scope, mutable, ::answered)

    // What the saved strategy makes of the sample, kept until either changes.
    private var savedSample: Sample? = null
    private var reading: Job? = null
    private val undone = ArrayDeque<Strategy>()
    private val redone = ArrayDeque<Strategy>()

    init {
        scope.launch {
            val opened = pages.open(name, firstSample, allowColumns)
            val strategy = opened?.draft ?: opened?.strategy
            mutable.update {
                it.copy(
                    loaded = true,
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
                )
            }
            if (strategy?.api != null) {
                val connections = pages.connections(name)
                mutable.update { it.copy(connections = connections) }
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
            if (download != null) openDownload(download) else open(pages.file(sample), sample.name)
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
                    openDownload(OpenedDownload(DownloadFile.exchanges(content)))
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
        // A file that says no account is tried as one whose account was chosen.
        val account = opened.file.account ?: AccountRecord(listOf(Fact("The chosen account")), emptyList())
        tried = { strategy, onRow -> opened.sample(strategy, account, onRow) }
        savedSample = null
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
        mutable.update { it.copy(otherFits = others, reading = null, changes = null, fits = null) }
        read()
    }

    private suspend fun openDownload(download: OpenedDownload) {
        tried = { strategy, _ -> download.sample(strategy) }
        savedSample = null
        mutable.update { it.copy(otherFits = emptyList(), reading = null, changes = null, fits = null) }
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
        mutable.update { it.copy(sampleProblem = reason, reading = null, changes = null, fits = null, otherFits = emptyList()) }
    }

    private fun read() {
        val sampled = tried ?: return
        val draft = state.value.draft ?: return
        // Something half typed: what could last be tried stays.
        if (state.value.problems.isNotEmpty()) return
        val saved = state.value.saved ?: draft
        val previous = reading
        reading =
            scope.launch {
                previous?.cancelAndJoin()
                mutable.update { it.copy(readingRows = 0, sampleProblem = null) }
                try {
                    val [sample, view, changes] =
                        withContext(dispatcher) {
                            val sample =
                                sampled(draft) { done ->
                                    if (done % ROWS_PER_STEP == 0) mutable.update { it.copy(readingRows = done) }
                                }
                            val before = savedSample ?: (if (saved == draft) sample else sampled(saved) {}).also { savedSample = it }
                            val rows = sample.sheets.flatMap { it.cells.keys }
                            Triple(
                                sample,
                                sample.view(if (draft.api != null) "item" else "row"),
                                ChangesView(compareReadings(before.output, sample.output, rows)),
                            )
                        }
                    mutable.update { it.copy(reading = view, changes = changes, fits = sample.fits, readingRows = null) }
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
            )
        }
        read()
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

    /** Removes the request at [index], and shows the one that took its place. */
    fun removeRequest(index: Int) {
        change { it.withRequestRemoved(index) }
        chooseRequest(
            minOf(
                index,
                (
                    state.value.draft
                        ?.requests
                        ?.size ?: 1
                ) - 1,
            ).coerceAtLeast(0),
        )
    }

    fun filter(filter: RowFilter) = mutable.update { it.copy(filter = filter) }

    fun chooseRow(row: SourceRow) = mutable.update { it.copy(row = row) }

    fun chooseRule(
        list: RuleList,
        rule: Int?,
    ) = mutable.update { it.copy(list = list, rule = rule) }

    /** Saves the draft in place of the strategy of its name, and then calls [onSaved]. */
    fun save(onSaved: () -> Unit = {}) {
        val current = state.value
        val draft = current.draft ?: return
        if (!current.canSave) return
        scope.launch {
            try {
                pages.save(draft)
            } catch (refusal: IllegalArgumentException) {
                mutable.update { it.copy(notice = refusal.message ?: "It couldn't be saved") }
                return@launch
            }
            savedSample = null
            mutable.update { it.copy(saved = draft, new = false, builtIn = false, notice = "Saved") }
            read()
            onSaved()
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
        mutable.update { it.copy(text = null, textProblems = emptyList()) }
        put(saved, remember = null)
    }
}
