package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.SaveQueue

// The terminal's forms and actions. A form is a page of lines: Enter on a field asks for it, Enter on an action does it.
// What writes isn't offered while the database is locked.

/** One [action] as a line, or none while it can't be chosen. */
internal fun PlaceScope.actionLine(
    action: PageAction,
    key: Any = "action ${action.label}",
    indent: String = "",
): Line? =
    if (action.enabled && !(action.writes && locked)) {
        Line("$indent[${action.label}]", key = key, open = action.run)
    } else {
        null
    }

internal fun MutableList<Line>.offer(
    scope: PlaceScope,
    label: String,
    key: Any = "action $label",
    writes: Boolean = true,
    run: () -> Unit,
) {
    scope.actionLine(PageAction(label, writes = writes, run = run), key)?.let { add(it) }
}

/** A field of a form, which Enter asks for. A dash empties it, and an empty answer leaves it. */
internal fun PlaceScope.field(
    label: String,
    value: String,
    key: Any = "field $label",
    apply: suspend (String) -> Unit,
): Line =
    Line("$label: $value", key = key, open = {
        ask("$label (- to empty it)", value) { typed -> apply(if (typed == "-") "" else typed) }
    })

/** A field that is chosen from [options]. */
internal fun <T> PlaceScope.choiceField(
    label: String,
    shown: String,
    options: List<Pair<T, String>>,
    chosen: T?,
    key: Any = "field $label",
    apply: (T) -> Unit,
): Line =
    Line("$label: $shown", key = key, open = {
        pickOne(label, options, chosen, apply = apply)
    })

internal fun <T> PlaceScope.pickOne(
    title: String,
    options: List<Pair<T, String>>,
    chosen: T?,
    pinned: Int = 0,
    apply: (T) -> Unit,
) {
    val labels = options.map { it.second }
    val at = options.indexOfFirst { it.first == chosen }
    session.pick(
        title,
        labels.indices.map {
            it to labels[it]
        },
        if (at >= 0) setOf(at) else emptySet(),
        single = true,
        pinned = pinned,
    ) { picked ->
        picked.singleOrNull()?.let { apply(options[it].first) }
    }
}

/** Chooses one of [names], or types a new one. */
internal fun PlaceScope.pickOrType(
    title: String,
    names: List<String>,
    typedLabel: String = "Type another",
    apply: (String) -> Unit,
) {
    pickOne(title, listOf("" to "$typedLabel …") + names.map { it to it }, null, pinned = 1) { picked ->
        if (picked.isNotEmpty()) {
            apply(picked)
        } else {
            // What was typed to look for it is most likely the new name.
            val looked =
                session.picker
                    ?.select
                    ?.filter
                    ?.text
                    .orEmpty()
                    .takeUnless { typedLabel.contains(it, ignoreCase = true) }
            ask(title, looked.orEmpty()) { if (it.isNotBlank()) apply(it.trim()) }
        }
    }
}

/** A tick, which Enter sets and takes off. */
internal fun tick(
    label: String,
    on: Boolean,
    key: Any = "tick $label",
    indent: String = "",
    toggle: (Boolean) -> Unit,
): Line = Line("$indent${if (on) "[x]" else "[ ]"} $label", key = key, open = { toggle(!on) })

/** [line], which saves when it is chosen: only to be read while the database is locked. */
internal fun PlaceScope.saves(line: Line): Line = if (locked) line.copy(key = null, open = null) else line

/** Saved, or what has to be agreed to first, or why not. */
internal fun PlaceScope.settle(
    outcome: SaveOutcome<Preview>,
    done: () -> Unit = {},
) {
    when (outcome) {
        is SaveOutcome.Saved -> {
            done()
        }

        is SaveOutcome.Refused -> {
            prompter.error(outcome.reason)
        }

        is SaveOutcome.Asks -> {
            val preview = outcome.preview
            session.proposal =
                Proposal(preview.title, preview.lines, "Save", {
                    val confirmed = outcome.confirm()
                    if (confirmed is SaveOutcome.Refused) {
                        confirmed.reason
                    } else {
                        settle(confirmed, done)
                        null
                    }
                })
        }
    }
}

/** The page over every other while something waits to be agreed to. */
@Composable
internal fun ProposalPage(
    scope: PlaceScope,
    proposal: Proposal,
) {
    val cursor = scope.session.proposalCursor
    val lines = proposal.lines.flatMap { wrap(it, scope.width) }.map { Line(it) }
    val header = listOf(heading(proposal.title), note("y ${proposal.label} · Esc Don't ${proposal.label.lowercase()}"))

    fun keys(event: KeyEvent): Boolean {
        when (event.key) {
            "y" -> {
                if (scope.locked) return true
                scope.session.proposal = null
                scope.act { proposal.confirm()?.let(scope.prompter::error) }
            }

            "Escape" -> {
                scope.session.proposal = null
                proposal.dismiss()
            }

            else -> {
                return false
            }
        }
        return true
    }

    Page(header, lines, cursor, scope.width, scope.height, ::keys)
}

/** Says what became of the saves of [queue] that nobody waits for, and asks when one goes further than the page. */
@Composable
internal fun <K : Any, P> SaveWatch(
    scope: PlaceScope,
    queue: SaveQueue<K, P>,
    title: String,
    words: (P) -> List<String>,
) {
    val saves by queue.state.collectAsState()
    val asking = saves.asking
    LaunchedEffect(asking) {
        if (asking != null) {
            scope.session.proposal =
                Proposal(title, words(asking.preview), "Save", {
                    queue.answer(true)
                    null
                }, dismiss = { queue.answer(false) })
        }
    }
    LaunchedEffect(saves.refused) {
        for ([key, reason] in saves.refused) {
            scope.prompter.error("Couldn't save: $reason")
            queue.reopened(key)
        }
    }
}

/** The colour of what stands out. */
internal val ALERT = Color.Yellow

/** Chooses whose things the lists show. */
internal fun PlaceScope.pickPeople() =
    act {
        val people = pages.people.people()
        session.pick("People", people.map { it.id to it.name }, filteredPeople(pages.chosenPeople, people)) { pages.choosePeople(it) }
    }

/** What can be done with something, chosen from a list. */
internal fun PlaceScope.menu(
    title: String,
    actions: List<PageAction>,
) {
    val offered = actions.filter { it.enabled && !(it.writes && locked) }
    if (offered.isEmpty()) {
        prompter.warn(if (locked) "Editing is locked" else "Nothing can be done with it")
        return
    }
    pickOne(title, offered.indices.map { it to offered[it].label }, null) { offered[it].run() }
}

/** Does [work], which saves or asks first. */
internal fun PlaceScope.saving(
    done: () -> Unit = {},
    work: suspend () -> SaveOutcome<Preview>,
) = act { settle(work(), done) }
