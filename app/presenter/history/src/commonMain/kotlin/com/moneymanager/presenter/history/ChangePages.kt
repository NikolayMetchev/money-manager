package com.moneymanager.presenter.history

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.CategoryChange
import com.moneymanager.database.Ledger
import com.moneymanager.database.TransactionVersion
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.previewOnCopy
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.LeftAlone
import com.moneymanager.importer.UndoPlan
import com.moneymanager.importer.UndoRefusal
import com.moneymanager.importer.planUndo
import com.moneymanager.importer.workedOutAgainBy
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.query.AlteredPayment
import com.moneymanager.query.ChangeFacts
import com.moneymanager.query.ChangeQueries
import com.moneymanager.query.ChangedSourceKind
import com.moneymanager.query.EntityChange
import com.moneymanager.query.HistoryQueries
import com.moneymanager.query.SourceAct
import kotlinx.coroutines.withContext

/** Accounts and names that are listed; the rest is counted. */
private const val NAMES_SHOWN = 100

/** Up to this many different values before, each is counted. */
private const val VALUES_COUNTED = 5

/** The facts of an account whose value is an id, which says nothing. */
private val ID_FACTS = setOf("OWNER", "NOT_OWNER", "MERGED_INTO", "FEE_ACCOUNT", "LOCATION")

/** The page of one change, and the preview of undoing it. */
class ChangePages(
    private val ledger: Ledger,
    private val stamp: () -> ChangeStamp,
) {
    private val database = ledger.database
    private val queries = ChangeQueries(database)

    /** Null if there is no such change. It can take seconds where the change altered thousands of payments. */
    suspend fun change(id: Long): ChangePage? =
        withContext(ioDispatcher) {
            val facts = facts(id) ?: return@withContext null
            val wording = wordingOf(facts)
            val plan = database.planUndo(id, stamp())
            val decimals = decimals()
            val altered = if (facts.altered > 0) queries.altered(id) else emptyList()
            val [gone, changed] = altered.partition { it.after == null }
            val accounts = queries.accounts(id).map { [account, name] -> Pick(account, name) }
            val links = links(facts, plan)
            val [nameCount, names] = names(id)
            ChangePage(
                id,
                wording.title,
                listOf(momentText(facts.happenedAt), facts.device),
                answer(facts, changed.size),
                verdict(facts, plan),
                links,
                when {
                    plan !is UndoPlan.Possible -> null
                    facts.undid != null -> "Do it again"
                    else -> "Undo"
                },
                if (plan is UndoPlan.Refused && facts.undoneBy == null) whyNot(facts, plan) else "",
                changed.size,
                kinds(changed, decimals),
                gone.map { row(it.transaction, it.before, decimals).copy(transaction = null) },
                facts.made,
                accounts,
                nameCount,
                names,
                facts.categories
                    .zip(facts.categoryIds) { change, category -> NameLine(categoryLine(facts, change), CategoryRef(category)) }
                    .distinct(),
                facts.sources
                    .filter { it.kind != ChangedSourceKind.TYPED }
                    .map { SourceLink(it.source, it.name) },
                decided(facts),
            )
        }

    /** The newest [limit] payments that the change made and that are still there. */
    suspend fun made(
        change: Long,
        limit: Int,
        search: String = "",
        account: Long = 0,
    ): List<PaymentRow> {
        val decimals = decimals()
        return queries.made(change, limit, account, search).map { payment ->
            val leg = payment.legs.firstOrNull { BigDecimal(it.amount) < BigDecimal.ZERO } ?: payment.legs.firstOrNull()
            PaymentRow(
                payment.transaction,
                dayText(payment.date),
                payment.description.ifBlank { "A payment" },
                listOfNotNull(leg?.let { money(it.amount, it.asset, decimals) }),
                accounts = payment.legs.mapNotNull { it.accountId }.toSet(),
                day = payment.date,
                exact = listOfNotNull(leg?.let { it.amount to it.asset }),
            )
        }
    }

    /**
     * What undoing [change] would do. Nothing is saved. [confirm] and [dismiss] are what the two buttons of the report
     * call.
     */
    suspend fun previewUndo(
        change: Long,
        confirm: () -> Unit,
        dismiss: () -> Unit,
    ): UndoStep =
        withContext(ioDispatcher) {
            val facts = facts(change) ?: return@withContext UndoStep(refused = "The change is gone")
            when (val plan = database.planUndo(change, stamp())) {
                is UndoPlan.Refused -> {
                    UndoStep(refused = whyNot(facts, plan))
                }

                is UndoPlan.Possible -> {
                    val preview = ledger.previewOnCopy(plan.request)
                    if (preview.report.status == RequestStatus.READY) {
                        UndoStep(
                            view = undoView(facts, plan.left, preview.report, saved = false, confirm, dismiss),
                            save = { save(change, facts, plan.left, preview, confirm, dismiss) },
                        )
                    } else {
                        UndoStep(
                            refused =
                                preview.report.problems
                                    .joinToString(" ")
                                    .ifEmpty { "It couldn't be undone" },
                        )
                    }
                }
            }
        }

    private suspend fun save(
        change: Long,
        facts: ChangeFacts,
        left: List<LeftAlone>,
        preview: Change,
        confirm: () -> Unit,
        dismiss: () -> Unit,
    ): UndoStep =
        withContext(ioDispatcher) {
            val report = preview.confirm()
            when (report.status) {
                RequestStatus.SAVED -> UndoStep(view = undoView(facts, left, report, saved = true, confirm, dismiss))

                // Something was saved meanwhile, so what undoing does is worked out again.
                RequestStatus.STALE -> previewUndo(change, confirm, dismiss)

                else -> UndoStep(refused = report.problems.joinToString(" ").ifEmpty { "It couldn't be undone" })
            }
        }

    private suspend fun facts(id: Long): ChangeFacts? = queries.changes(listOf(id)).singleOrNull()

    private suspend fun wordingOf(facts: ChangeFacts): Wording = wording(facts, facts.undid?.let { facts(it) })

    private suspend fun decimals(): Map<String, Int> =
        database.repositories.assets
            .assets()
            .flatMap { asset -> asset.decimals?.let { listOf(asset.symbol to it.toInt(), asset.name to it.toInt()) }.orEmpty() }
            .toMap()

    private fun answer(
        facts: ChangeFacts,
        changed: Int,
    ): String {
        val categorised = facts.decisions.filter { "CATEGORY" in it.facts }
        val category =
            categorised
                .map { it.category }
                .distinct()
                .singleOrNull()
        if (categorised.isNotEmpty() && categorised.size == facts.decisions.size && !category.isNullOrEmpty()) {
            val count = categorised.size.toLong()
            return "${payments(count)} ${if (count == 1L) "has" else "have"} the category $category."
        }
        val gone = facts.gone
        return when (changed) {
            0 if facts.made == 0L && gone == 0L -> {
                if (facts.sources.any { it.act == SourceAct.ADDED }) "Nothing new. The source is kept." else "No payment changed."
            }

            0 if gone == 0L -> {
                "${payments(facts.made, "new ")}."
            }

            else -> {
                "${payments(changed.toLong())} changed. ${countAndVerb(facts.made)} new, and ${countAndVerb(gone)} gone."
            }
        }
    }

    private fun countAndVerb(count: Long): String =
        when (count) {
            0L -> "none are"
            1L -> "1 is"
            else -> "$count are"
        }

    private fun verdict(
        facts: ChangeFacts,
        plan: UndoPlan,
    ): VerdictLine {
        val reason = (plan as? UndoPlan.Refused)?.reason
        return when {
            facts.undoneBy != null -> VerdictLine(Standing.NOT_CHECKED, "It has been undone")
            reason == UndoRefusal.NOTHING_LEFT -> VerdictLine(Standing.NOT_CHECKED, "Later changes have replaced it")
            reason == UndoRefusal.REMOVED_SINCE -> VerdictLine(Standing.NOT_CHECKED, "What it added has been removed since")
            reason == UndoRefusal.ERASED_SINCE -> VerdictLine(Standing.NOT_CHECKED, "It has been erased since")
            plan.left.isNotEmpty() -> VerdictLine(Standing.NOT_CHECKED, "Partly replaced by later changes")
            else -> VerdictLine(Standing.AGREES, "It is in force")
        }
    }

    private suspend fun links(
        facts: ChangeFacts,
        plan: UndoPlan,
    ): List<ChangeLink> {
        val since = plan.left.mapNotNull { it.since() }.distinct()
        val others = queries.changes((since + listOfNotNull(facts.undid, facts.undoneBy)).distinct()).associateBy { it.id }

        suspend fun named(
            id: Long,
            before: String,
        ): ChangeLink? =
            others[id]?.let { other ->
                ChangeLink("$before: ${wordingOf(other).title}, ${dayText(localTime(other.happenedAt).date.toString())}", id)
            }
        return listOfNotNull(
            facts.undid?.let { named(it, "What it undid") },
            facts.undoneBy?.let { named(it, "Undone by") },
        ) + (since - listOfNotNull(facts.undoneBy).toSet()).mapNotNull { named(it, "Changed again since") }
    }

    /** What stays as it is when the change is undone, in words. */
    private suspend fun leftLines(left: List<LeftAlone>): List<String> {
        val since = queries.changes(left.mapNotNull { it.since() }.distinct()).associateBy { it.id }
        return left
            .map { kept ->
                when (kept) {
                    is LeftAlone.CategoryInUse -> {
                        "A category that it added stays, as something uses it by now"
                    }

                    is LeftAlone.EntityInUse -> {
                        "An account or person that it added stays, as something uses it by now"
                    }

                    else -> {
                        val later = kept.since()?.let(since::get)
                        if (later == null) {
                            "Something was changed again since"
                        } else {
                            "${wordingOf(later).title}, ${dayText(localTime(later.happenedAt).date.toString())}"
                        }
                    }
                }
            }.distinct()
    }

    private suspend fun whyNot(
        facts: ChangeFacts,
        plan: UndoPlan.Refused,
    ): String =
        when (plan.reason) {
            UndoRefusal.READ_AGAIN -> {
                "Reading again can't be undone. To get the old result, change the strategy back and read them again"
            }

            UndoRefusal.NEWER_VERSION -> {
                val version = database.workedOutAgainBy(facts.id).orEmpty()
                "This came with Money Manager $version, and can't be undone. A payment that is wrong now can be corrected"
            }

            UndoRefusal.ERASED -> {
                "Erasing can't be undone. The content is gone from this database"
            }

            UndoRefusal.ERASED_SINCE -> {
                "It has been erased since, so it can't be restored"
            }

            UndoRefusal.DELETED -> {
                "Deleting can't be undone. It can be added again"
            }

            UndoRefusal.REMOVED_SINCE -> {
                val since =
                    plan.left
                        .mapNotNull { it.since() }
                        .maxOrNull()
                        ?.let { facts(it) }
                if (since == null) {
                    "What this added has been removed since"
                } else {
                    "It was removed on ${dayText(localTime(since.happenedAt).date.toString())}"
                }
            }

            UndoRefusal.NOTHING_LEFT -> {
                "Nothing of it is left to undo"
            }
        }

    private suspend fun names(change: Long): Pair<Int, List<NameLine>> {
        // Each source that says a thing writes it, and it is said once.
        val facts = HistoryQueries(database).change(change).entities.distinct()
        val lines = facts.take(NAMES_SHOWN).map(::nameLine)
        val more = facts.size - lines.size
        return facts.size to if (more > 0) lines + NameLine("and $more more") else lines
    }

    private fun nameLine(fact: EntityChange): NameLine {
        val did = if (fact.added) "added" else "removed"
        val value = fact.value.takeUnless { fact.label.uppercase().replace(' ', '_') in ID_FACTS || it.toLongOrNull() != null }
        val what = listOfNotNull(fact.label, value).joinToString(" ")
        // What is gone altogether has no kind any more, so nothing says which page it had.
        val ref =
            when (fact.kind) {
                "ACCOUNT" -> AccountRef(fact.entity)
                "PERSON" -> PersonRef(fact.entity)
                "ASSET" -> AssetPageRef(fact.entity)
                else -> null
            }
        return NameLine(listOfNotNull(fact.name, "$what $did").joinToString(": "), ref)
    }

    private fun categoryLine(
        facts: ChangeFacts,
        change: CategoryChange,
    ): String {
        val words = wording(facts.copy(categories = listOf(change), decisions = emptyList(), entities = emptyList(), sources = emptyList()))
        return "${words.title.removePrefix("You ").replaceFirstChar { it.uppercase() }}: ${words.under}"
    }

    private fun decided(facts: ChangeFacts): List<String> {
        val given =
            facts.decisions
                .filter { "CATEGORY" in it.facts }
                .groupingBy { it.category }
                .eachCount()
                .map { [category, count] -> "Category ${category.ifEmpty { "none" }}, for ${payments(count.toLong())}" }
        val others = facts.decisions.count { "CATEGORY" !in it.facts }
        return given +
            listOfNotNull(
                "$others other ${if (others == 1) "decision" else "decisions"}".takeIf { others > 0 },
                "${facts.withdrawn} taken back".takeIf { facts.withdrawn > 0 },
            )
    }

    private suspend fun undoView(
        facts: ChangeFacts,
        left: List<LeftAlone>,
        report: ImportReport,
        saved: Boolean,
        confirm: () -> Unit,
        dismiss: () -> Unit,
    ) = undoReport(
        facts,
        wordingOf(facts).title,
        leftLines(left),
        report,
        saved,
        database,
        confirm,
        dismiss,
    )

    private fun kinds(
        changed: List<AlteredPayment>,
        decimals: Map<String, Int>,
    ): List<KindGroup> {
        val found =
            changed.flatMap { payment ->
                val before = payment.before
                val after = checkNotNull(payment.after)
                val row = row(payment.transaction, after, decimals)
                val differs = differences(before, after, decimals)
                if (differs.isEmpty()) {
                    listOf(Found(Kind.SOURCES, row, ""))
                } else {
                    differs.map { [kind, old, new] -> Found(kind, row.copy(note = "$old → $new"), old) }
                }
            }
        return Kind.entries.mapNotNull { kind ->
            val of = found.filter { it.kind == kind }.sortedByDescending { it.row.date }
            if (of.isEmpty()) return@mapNotNull null
            val values = of.groupingBy { it.before }.eachCount()
            val before =
                if (kind.counted && of.size > 1 && values.size <= VALUES_COUNTED) {
                    values.entries.sortedByDescending { it.value }.map { "${it.value} had ${it.key}" }
                } else {
                    emptyList()
                }
            KindGroup(kind.name, kind.title, before, of.first().row.note, of.map { it.row })
        }
    }

    private fun row(
        transaction: Long,
        version: TransactionVersion,
        decimals: Map<String, Int>,
    ): PaymentRow {
        val leg = version.legs.firstOrNull { BigDecimal(it.amount) < BigDecimal.ZERO } ?: version.legs.firstOrNull()
        return PaymentRow(
            transaction,
            dayText(version.date),
            version.description.ifBlank { "A payment" },
            listOfNotNull(leg?.let { money(it.amount, it.asset.orEmpty(), decimals) }),
            accounts = version.legs.mapNotNull { it.accountId }.toSet(),
            day = version.date,
            exact = listOfNotNull(leg?.let { it.amount to it.asset.orEmpty() }),
        )
    }

    private fun money(
        amount: String,
        asset: String,
        decimals: Map<String, Int>,
    ): Figure = figure(BigDecimal(amount), asset, decimals[asset] ?: 0)

    private fun differences(
        before: TransactionVersion,
        after: TransactionVersion,
        decimals: Map<String, Int>,
    ): List<Triple<Kind, String, String>> {
        val found = mutableListOf<Triple<Kind, String, String>>()

        fun compare(
            kind: Kind,
            old: String,
            new: String,
        ) {
            if (old != new) found += Triple(kind, old, new)
        }
        compare(Kind.DESCRIPTION, before.description, after.description)
        compare(Kind.DATE, dayText(before.date), dayText(after.date))

        fun amounts(version: TransactionVersion) =
            version.legs
                .map { money(it.amount, it.asset.orEmpty(), decimals).toString() }
                .sorted()
                .joinToString(", ")

        fun accounts(version: TransactionVersion) =
            version.legs
                .mapNotNull { it.account }
                .distinct()
                .sorted()
                .joinToString(", ")
        compare(Kind.AMOUNT, amounts(before), amounts(after))
        compare(Kind.ACCOUNT, accounts(before), accounts(after))
        compare(Kind.CATEGORY, categoryText(before), categoryText(after))
        compare(Kind.HAPPENED, happened(before), happened(after))
        return found
    }

    private fun categoryText(version: TransactionVersion): String =
        version.category
            .orEmpty()
            .joinToString(" / ")
            .ifEmpty { "no category" }

    private fun happened(version: TransactionVersion): String = if (version.void == null) "counted" else "didn't happen"
}

/** The ways a payment can differ. [counted] ones say how many had what before. */
private enum class Kind(
    val title: String,
    val counted: Boolean = false,
) {
    DESCRIPTION("Another description"),
    DATE("Another date"),
    AMOUNT("Another amount"),
    ACCOUNT("Another account", counted = true),
    CATEGORY("Another category", counted = true),
    HAPPENED("Didn't happen, or does again", counted = true),
    SOURCES("Only who says it"),
}

private class Found(
    val kind: Kind,
    val row: PaymentRow,
    val before: String,
)

private fun LeftAlone.since(): Long? =
    when (this) {
        is LeftAlone.Source -> since
        is LeftAlone.Decision -> since
        is LeftAlone.Fact -> since
        is LeftAlone.Setting -> since
        is LeftAlone.Category -> since
        is LeftAlone.CategoryInUse, is LeftAlone.EntityInUse -> null
    }
