package com.moneymanager.presenter.history

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.matchesQuery

/** A payment as a change's lists show it. */
data class PaymentRow(
    /** Null if it is gone. */
    val transaction: Long?,
    val date: String,
    val text: String,
    val amounts: List<Figure>,
    /** What differs, as "old → new". */
    val note: String = "",
    val accounts: Set<Long> = emptySet(),
    /** The day as `2026-05-02`. */
    val day: String = "",
    /** [amounts] as decimal numbers, each with its asset, for what isn't read by a person. */
    val exact: List<Pair<String, String>> = emptyList(),
)

/** The rows that have [search] in them and are of [account], or of any if it is zero. */
fun narrowed(
    rows: List<PaymentRow>,
    search: String,
    account: Long,
): List<PaymentRow> =
    rows.filter { row ->
        (account == 0L || account in row.accounts) && matchesQuery(search, row.text, row.note)
    }

/** The payments that differ in one way. */
data class KindGroup(
    val key: String,
    /** "Another description". */
    val title: String,
    /** What they were before, such as "27 had no category", where that is said in few words. */
    val before: List<String>,
    val example: String,
    val rows: List<PaymentRow>,
)

/** Another change that this one has to do with. */
data class ChangeLink(
    val says: String,
    val change: Long,
)

/** A source that the change touched. */
data class SourceLink(
    val source: Long,
    val name: String,
)

/** A thing that the change altered, which leads to its page where it has one. */
data class NameLine(
    val says: String,
    val ref: PageRef? = null,
)

/** The page of one change. */
data class ChangePage(
    val change: Long,
    val title: String,
    /** When and on which device. */
    val facts: List<String>,
    /** What came of it, in a sentence. */
    val answer: String,
    val verdict: VerdictLine,
    val links: List<ChangeLink>,
    /** "Undo" or "Do it again", or null if there is no such thing: [whyNot] says why. */
    val undo: String?,
    val whyNot: String,
    /** How many payments changed, and in what ways. */
    val changed: Int,
    val kinds: List<KindGroup>,
    val gone: List<PaymentRow>,
    /** How many payments it made. They are read in parts. */
    val made: Long,
    /** The accounts that its lists can be narrowed to. */
    val accounts: List<Pick>,
    /** How many things it did to accounts and names, of which [names] has the first. */
    val nameCount: Int,
    /** What it did to accounts and names, and to categories. */
    val names: List<NameLine>,
    val categories: List<NameLine>,
    val sources: List<SourceLink>,
    /** What was decided. */
    val decided: List<String>,
)
