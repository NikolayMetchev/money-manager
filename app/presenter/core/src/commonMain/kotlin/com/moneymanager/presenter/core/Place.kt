package com.moneymanager.presenter.core

import com.moneymanager.importengineapi.FolderLink
import kotlinx.serialization.Serializable

/**
 * A place in the app, which answers one question (docs/v2/design/ui/README.md, "Places"), in the order they are shown.
 *
 * A small screen has no room for all of them: those that aren't [onSmallScreens] are behind "More" there.
 */
@Serializable
enum class Place(
    val title: String,
    val question: String,
    val onSmallScreens: Boolean = false,
    /** Whether the filter by person applies here. */
    val filteredByPerson: Boolean = true,
) {
    OVERVIEW("Overview", "How do things stand and is anything waiting?"),
    ACCOUNTS("Accounts", "What do I have, and where?", onSmallScreens = true),
    TRANSACTIONS("Transactions", "What happened?", onSmallScreens = true),
    PAY("Pay", "What did I earn, what was taken off, and is it right?", onSmallScreens = true),
    SPENDING("Spending", "What did the money go on?"),
    TO_DO("To do", "What does the app need from me?", onSmallScreens = true),
    SOURCES("Sources", "What has the app been told, and by whom?", filteredByPerson = false),
    CHECKS("Checks", "Does it all agree with what others say?"),
    HISTORY("History", "What changed, when and why?", filteredByPerson = false),
    SET_UP("Set-up", "How is it all arranged?", filteredByPerson = false),
    ;

    companion object {
        /** Where the app opens when no place is remembered. */
        val FIRST = OVERVIEW
    }
}

/**
 * The page of a transaction, which every list leads to. With [unfolded] the reasons of that amount are open, and with
 * [change] that entry of its history is.
 */
data class TransactionRef(
    val transaction: Long,
    val unfolded: Long? = null,
    val change: Long? = null,
) : PageRef

/** The page of an event that isn't counted, found by the oldest of its records: it has no transaction. */
data class NotCountedRef(
    val record: Long,
) : PageRef

/** To do with only the questions about one account. */
data class AccountQuestionsRef(
    val account: Long,
) : PageRef

/** The page of the statement balances of one account in one asset. [account] is null for one that isn't known. */
data class BalanceCheckRef(
    val account: Long?,
    val name: String,
    val asset: String,
) : PageRef

/** A page that the filter by person applies to, though its place as a whole has none. */
interface FilteredByPerson : PageRef

/** The one search over everything. It takes the whole width until something that it found is opened beside it. */
data object SearchRef : WholeWidth

/** The page of one change in History. */
data class ChangeRef(
    val change: Long,
) : PageRef

/** A page that takes the whole width, without the list or page that it was opened from beside it. */
interface WholeWidth : PageRef

/** The editor of the strategy [name], tried on the file [source] where one is named. */
data class StrategyRef(
    val name: String,
    val source: Long? = null,
    /** Its draft also allows the columns of [source] that it doesn't know, as after a bank adds one. */
    val allowColumns: Boolean = false,
) : WholeWidth

/** Where a strategy is started that no file of the database asks for: a sample is chosen, or an API. */
data object AddStrategyRef : WholeWidth

/** The page of a comparison. */
data class ComparisonRef(
    val comparison: String,
) : PageRef

/** One event of a comparison, by its record. */
data class ComparedEventRef(
    val comparison: String,
    val record: Long,
) : PageRef

/** Pay's form for the file [source] that nothing read, to type it as a payslip or P60. */
data class TypePayRef(
    val source: Long,
    val folderLink: FolderLink? = null,
) : WholeWidth
