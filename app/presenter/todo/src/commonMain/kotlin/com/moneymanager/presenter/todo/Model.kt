package com.moneymanager.presenter.todo

import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.QuestionRef
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.transactions.JoinComparison
import com.moneymanager.query.WaitingFolderFile
import kotlinx.datetime.LocalDate

/** The page of one question. */
data class QuestionPageRef(
    val question: QuestionRef,
) : PageRef

/** The part of the list that a question is in. */
enum class ToDoPart(
    val title: String,
) {
    NOT_ADDED("Not added yet"),
    NOT_SETTLED("Not settled yet"),
    WORTH_A_LOOK("Worth a look"),
}

/** One question as a line of the list. */
data class ToDoLine(
    val ref: QuestionPageRef,
    val title: String,
    val about: String,
)

/** Questions of one part, the first of them, and how many there are. */
data class ToDoGroup(
    val part: ToDoPart,
    val lines: List<ToDoLine>,
    val total: Int,
)

data class ToDoList(
    /** The questions that keep an amount from being right. It is the number on the icon. */
    val number: Int,
    val groups: List<ToDoGroup>,
    val putOff: List<ToDoLine>,
    /** How many the filter by person leaves out. */
    val others: Int,
) {
    val isEmpty: Boolean get() = groups.isEmpty()
}

/** What one source says about a question. */
data class Said(
    val source: String,
    val date: String,
    val words: String,
    val amounts: List<Figure>,
    /** The payment that it is counted in, or null while it isn't. */
    val transaction: Long?,
    /** Its place in the source, or else the source. */
    val opens: PageRef? = null,
)

/** A way on from a question that nothing here answers. */
data class Lead(
    val label: String,
    val place: Place,
)

/** An account or an asset that isn't in the app: a name for it makes it, with [facts]. */
data class NewThing(
    val label: String,
    val kind: EntityKind,
    val facts: List<TypedFact>,
)

/** A pair of payments that a tick says are one. */
data class PairLine(
    val records: List<Long>,
    val date: String,
    val words: String,
    val amount: Figure,
    val transaction: Long?,
    /** What its tick answers. */
    val yes: Answer,
)

/**
 * Files that wait to be told which account they are for: one that was added by hand, whose [source] is set, or those of
 * a directory of a folder.
 */
data class FileChoice(
    val files: List<String>,
    val accounts: List<Pick>,
    val source: Long? = null,
    val folder: Long? = null,
    /** Empty for the folder itself. */
    val directory: String = "",
    /** The folder, and the directory in it, that [files] are in, as a person knows them. */
    val where: String = "",
)

/** What choosing an account for all of [FileChoice.where] does, besides reading the files. */
fun FileChoice.scope(): String =
    "Other folders aren't touched. For everything in $where includes the folders inside it that have no account of their own, " +
        "and is remembered at once. Either way you then see what would be added, and this question stays until you choose Add there. " +
        "A folder set to add without asking saves its files first and lists them afterwards."

/** One answer to a question. It is saved as one change. */
data class Answer(
    val label: String,
    val detail: String = "",
    val edits: List<Edit> = emptyList(),
    val decisions: List<RequestDecision> = emptyList(),
    val typed: List<TypedRecord> = emptyList(),
    /** Sources that a person typed, which are taken away. */
    val removes: List<SourceKey> = emptyList(),
    /** It settles more than what is on the page, so what it does is shown before it is saved. */
    val showFirst: Boolean = false,
    val ignoreFile: WaitingFolderFile? = null,
)

/** A choice of an account or an asset. */
data class Pick(
    val id: Long,
    val name: String,
)

/** One amount that a source left out. */
data class GapLine(
    val record: Long,
    val date: String,
    /** What was sent, as the source says it. */
    val sent: Figure,
    val transaction: Long?,
    /** What another source suggests, as a person reads it. */
    val suggestion: Answer?,
)

/** One payment of a name, which can be given to an account on its own. */
data class SplitLine(
    val line: Long,
    val date: String,
    val words: String,
    val amount: Figure,
    val transaction: Long?,
)

/** Payments that have something in common, which one choice ticks together. */
data class SplitGroup(
    val label: String,
    val lines: Set<Long>,
)

/** The payments of one name, to give some of them to one account and leave the rest. */
data class SplitForm(
    val lines: List<SplitLine>,
    val groups: List<SplitGroup>,
    val accounts: List<Pick>,
    /** It is open at first where the name is a person's, who often has more than one account. */
    val open: Boolean,
)

/** The form of gaps of one name on one account, which are saved together. */
data class GapForm(
    val name: String,
    /** A part of a payment, rather than another event, such as the other half of an exchange. */
    val part: Boolean,
    val lines: List<GapLine>,
    /** Where a part goes: the accounts to choose instead of the fee account of the one that paid. */
    val accounts: List<Pick>,
    val assets: List<Pick>,
    /** The asset that was sent. */
    val sentAsset: Long?,
    val payer: Long?,
    /** Where the last answer of this name put it, which is offered again. */
    val last: Pick? = null,
)

data class QuestionPage(
    val ref: QuestionRef,
    val title: String,
    val intro: String,
    /** What is wrong until it is answered. */
    val meanwhile: String,
    val said: List<Said>,
    /** What [said] is a list of. */
    val saidTitle: String = "What each source says",
    /** How many more there are than [said] shows. */
    val more: Int = 0,
    val answers: List<Answer> = emptyList(),
    val gap: GapForm? = null,
    val putOffUntil: LocalDate? = null,
    /** The two payments side by side, where the question is whether they are one. */
    val comparison: JoinComparison? = null,
    val leads: List<Lead> = emptyList(),
    val new: NewThing? = null,
    /** Pairs with a tick each, which [ToDoPages.pairsAnswer] answers. */
    val pairs: List<PairLine> = emptyList(),
    val files: FileChoice? = null,
    /** Payments that can be given to accounts some at a time, which [ToDoPages.splitAnswer] answers. */
    val split: SplitForm? = null,
    /** The strategy of a connection that can be downloaded again. */
    val retry: String? = null,
    /** "Something else …": the form that adds what none of the sources says. */
    val form: AddPaymentRef? = null,
    /** The question to open after this one is answered. */
    val next: QuestionPageRef? = null,
)
