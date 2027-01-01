package com.moneymanager.presenter.checks

import com.moneymanager.database.IntegrityProblem
import com.moneymanager.database.ProblemAbout
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.why.SourcePlaceRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One problem as the page lists it: what kind it is, the row it is about, and what shows that row if anything does. */
data class OwnProblem(
    val kind: String,
    val about: String,
    val ref: PageRef?,
)

/**
 * What the app's own check found. [report] is what a person can send to whoever looks into it: the kinds of problem and
 * the numbers of rows, with no name, amount or date in it.
 */
data class OwnFindings(
    val says: List<String>,
    val problems: List<OwnProblem>,
    val report: String,
)

/**
 * The app's check of itself. It only reads and mends nothing, and it is only seen when it finds something.
 * [check] runs the full audit. [startupCheck] may use a cheaper check when opening a database.
 */
class OwnCheck(
    /** Hears how many it found, each time that it ran. */
    private val ran: (found: Int) -> Unit = {},
    private val startupCheck: (suspend () -> List<IntegrityProblem>)? = null,
    private val check: suspend () -> List<IntegrityProblem>,
) {
    private val state = MutableStateFlow<OwnFindings?>(null)
    private val mutex = Mutex()
    private var ranFullCheck = false

    /** Null while it hasn't been run, or found nothing. */
    val found: StateFlow<OwnFindings?> = state.asStateFlow()

    suspend fun run() {
        mutex.withLock {
            publish(check())
            ranFullCheck = true
        }
    }

    suspend fun runAtStartup() {
        mutex.withLock {
            if (!ranFullCheck) publish((startupCheck ?: check)())
        }
    }

    private fun publish(problems: List<IntegrityProblem>) {
        state.value = if (problems.isEmpty()) null else findingsOf(problems)
        ran(problems.size)
    }
}

internal fun findingsOf(problems: List<IntegrityProblem>): OwnFindings {
    val says =
        problems.groupBy { it.about }.map { [about, of] ->
            val count = of.map { it.number }.distinct().size
            when (about) {
                ProblemAbout.TRANSACTION -> "${counted(count, "transaction")} ${if (count == 1) "doesn't" else "don't"} add up."
                ProblemAbout.ENTITY -> "${counted(count, "name")} of an account, person or asset ${isWrong(count)}."
                ProblemAbout.SOURCE -> "${counted(count, "source")} ${isWrong(count)}."
                ProblemAbout.LINE -> "${counted(count, "line")} of a source ${isWrong(count)}."
                ProblemAbout.CATEGORY -> "${if (count == 1) "1 category" else "$count categories"} ${isWrong(count)}."
                ProblemAbout.OTHER -> "${counted(of.size, "other thing")} ${isWrong(of.size)}."
            }
        }
    return OwnFindings(
        says,
        problems.map { OwnProblem(it.kind, aboutSays(it), refOf(it)) },
        problems.joinToString("\n", "What the app's own check found:\n", "\n") { it.toString() },
    )
}

private fun isWrong(count: Int): String = if (count == 1) "isn't as it should be" else "aren't as they should be"

private fun aboutSays(problem: IntegrityProblem): String {
    val number = problem.number ?: return ""
    val what = if (problem.about == ProblemAbout.OTHER) "row" else problem.about.name.lowercase()
    return "$what $number"
}

private fun refOf(problem: IntegrityProblem): PageRef? {
    val number = problem.number ?: return null
    return when (problem.about) {
        ProblemAbout.TRANSACTION -> TransactionRef(number)

        // Most are accounts. The page of one that isn't says that there is no such account.
        ProblemAbout.ENTITY -> AccountRef(number)

        ProblemAbout.SOURCE -> SourceRef(number)

        ProblemAbout.LINE -> SourcePlaceRef(null, number)

        ProblemAbout.CATEGORY, ProblemAbout.OTHER -> null
    }
}
