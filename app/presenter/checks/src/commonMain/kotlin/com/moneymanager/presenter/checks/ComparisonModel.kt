package com.moneymanager.presenter.checks

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure

/** The parts of a comparison, in the order they are shown. */
enum class ComparisonBucket(
    val title: String,
) {
    ONLY_THEIRS("Only they have"),
    ONLY_OURS("Only we have"),
    TO_THE_SECOND("Agree, to the second"),
    NEARLY("Agree, nearly"),
    SAID("Agree, you said so"),
    COUNTED("Counted from theirs"),
    IGNORED("Ignored"),
    NEVER_HAD("In coins that we never had"),
    NOT_COMPARED("Not compared"),
}

/** A part of a comparison, or in it one account of ours and one month of that. */
data class BucketKey(
    val bucket: ComparisonBucket,
    val account: Long? = null,
    val month: String? = null,
)

data class MonthGroup(
    val title: String,
    val key: BucketKey,
    val count: Int,
    /** Ignoring and counting can be done to all of them at once. */
    val records: List<Long>,
)

data class AccountGroup(
    val title: String,
    val account: Long,
    val count: Int,
    val months: List<MonthGroup>,
)

/** One part with its number. The accounts and months are for the parts that have rows that are worth finding. */
data class BucketView(
    val key: BucketKey,
    val count: Int,
    val groups: List<AccountGroup> = emptyList(),
    /** Such as why some aren't compared. */
    val notes: List<String> = emptyList(),
)

/** An account of theirs that nobody has linked. */
data class Whose(
    val name: String,
    val events: Int,
    /** The one of ours whose name is closest, if there is one. */
    val suggested: AccountPick?,
)

data class AccountPick(
    val id: Long,
    val name: String,
)

/** Which account of ours one of theirs is, and who said so. */
data class LinkLine(
    val name: String,
    /** Null for "none of ours". */
    val account: String?,
    val says: String,
    val decisions: Set<Long>,
)

data class ComparisonPage(
    val comparison: String,
    /** "12 only they have, 3 only we have." */
    val says: String,
    val covered: String,
    val files: Int,
    val sources: List<Long>,
    val whose: List<Whose>,
    val accounts: List<AccountPick>,
    val buckets: List<BucketView>,
    val links: List<LinkLine>,
    /** The assets that it has amounts in, to filter by. */
    val assets: List<AccountPick> = emptyList(),
)

/** Something that can be done to one row, with what it takes back or decides. */
sealed interface RowDeed {
    data class ItsRight(
        val records: List<Long>,
        val transactions: List<Long>,
    ) : RowDeed

    data class NotTheSame(
        val records: List<Long>,
        val transactions: List<Long>,
    ) : RowDeed

    data class Undo(
        val decisions: Set<Long>,
    ) : RowDeed
}

data class EventRow(
    val key: String,
    val ref: PageRef?,
    val title: String,
    val about: String,
    val amounts: List<Figure>,
    val note: String = "",
    val deeds: List<RowDeed> = emptyList(),
)

/** One of ours near an event, that can be chosen as the same. */
data class NearLine(
    val transaction: Long,
    val leg: Long,
    val date: String,
    val description: String,
    val account: String,
    val amount: Figure,
    /** The signed value and its asset, to add up. */
    val value: String,
    val asset: String,
    /** The event of theirs that it is paired with already. */
    val partner: String?,
    /** A person paired it, so that has to be undone first. */
    val locked: Boolean,
    val accountId: Long,
    val assetId: Long,
    val day: String,
    /** Blank if only the date is known. */
    val time: String,
)

/** A line of theirs whose account has no single account of ours. It has to be said before the event is counted. */
data class UnlinkedLine(
    val line: Long,
    val theirs: String,
    val words: String,
)

data class EventPage(
    val comparison: String,
    val record: Long,
    val title: String,
    val says: String,
    val lines: List<EventRow>,
    val source: Long,
    val near: List<NearLine>,
    /** Theirs that nothing of ours agrees with yet, by asset. */
    val missing: Map<String, String>,
    val decimals: Map<String, Int>,
    val accounts: List<AccountPick>,
    val unlinked: List<UnlinkedLine>,
    /** A part agrees already, so counting it would not add what is missing. */
    val partly: Boolean,
    val ignorable: Boolean,
    val countable: Boolean,
    /** What was said about it, each with what takes it back. */
    val said: List<SaidLine>,
    /** Says that no source covers the day of one of theirs, where counting it would be second best. */
    val uncovered: String? = null,
)

data class SaidLine(
    val words: String,
    val decisions: Set<Long>,
)

/** An account of theirs that the events to be counted name and nobody linked, with the lines that have it. */
data class UnlinkedName(
    val theirs: String,
    val lines: List<Long>,
)

/** What is to be said before [countable] are counted, and why the rest can't be. */
data class CountPlan(
    val countable: List<Long>,
    val cannot: List<String>,
    val unlinked: List<UnlinkedName>,
    val accounts: List<AccountPick>,
)
