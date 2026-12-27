package com.moneymanager.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.optional
import com.github.ajalt.clikt.parameters.options.convert
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.long
import com.github.ajalt.mordant.table.table
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.presenter.history.ChangePage
import com.moneymanager.presenter.history.ChangePages
import com.moneymanager.presenter.history.HistoryChoices
import com.moneymanager.presenter.history.HistoryPages
import com.moneymanager.presenter.history.PaymentRow
import com.moneymanager.presenter.history.Pick
import com.moneymanager.presenter.history.wording
import com.moneymanager.query.CauseFilter
import com.moneymanager.query.ChangeFacts
import com.moneymanager.query.ChangeFilter
import com.moneymanager.query.ChangeQueries
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock
import kotlin.time.Instant

private const val MAX_LIMIT = 1000
private const val MINUTES_SHOWN = 16

/** A line of History. */
@Serializable
internal data class ChangeLineJson(
    val id: Long,
    val happenedAt: String,
    val device: String,
    /** What caused it. */
    val title: String,
    /** What came of it. */
    val under: String,
    /** The change that it undid. */
    val undid: Long?,
    /** The change that undid it. */
    val undoneBy: Long?,
)

@Serializable
internal data class ChangeAmountJson(
    val amount: String,
    val asset: String,
)

@Serializable
internal data class ChangePaymentJson(
    /** Null once the payment is gone. */
    val id: Long?,
    val date: String,
    val description: String,
    val amounts: List<ChangeAmountJson>,
    /** What differs, as "old → new". */
    val note: String,
)

@Serializable
internal data class ChangedKindJson(
    val title: String,
    val payments: List<ChangePaymentJson>,
)

@Serializable
internal data class ChangeLinkJson(
    val says: String,
    val change: Long,
)

@Serializable
internal data class ChangeSourceJson(
    val id: Long,
    /** Empty once the file is erased. */
    val name: String,
)

/** One change, as its page says it. */
@Serializable
internal data class ChangeJson(
    val id: Long,
    val title: String,
    val facts: List<String>,
    val answer: String,
    val standing: String,
    /** "Undo" or "Do it again" where the app offers it, or null: [whyNot] says why. */
    val undo: String?,
    val whyNot: String,
    val links: List<ChangeLinkJson>,
    val changed: List<ChangedKindJson>,
    val gone: List<ChangePaymentJson>,
    val madeCount: Long,
    /** The newest of what it made, up to `--limit`. */
    val made: List<ChangePaymentJson>,
    val accountsAndNames: List<String>,
    val categories: List<String>,
    val decided: List<String>,
    val sources: List<ChangeSourceJson>,
)

internal class HistoryCommand : SuspendingCliktCommand(name = "history") {
    private val runtime by requireObject<CliRuntime>()
    private val change by argument("CHANGE", help = "The number of a change, to print it").long().optional()
    private val mine by option("--mine", help = "Only what I did").flag()
    private val cause by option("--cause", metavar = "files|hand|app", help = "Only files and downloads, by hand, or the app")
        .convert { value ->
            when (value.lowercase()) {
                "files" -> CauseFilter.SOURCES
                "hand" -> CauseFilter.BY_HAND
                "app" -> CauseFilter.APP
                else -> fail("Give files, hand or app")
            }
        }
    private val account by whatOption("--account", "Only what altered this account")
    private val person by whatOption("--person", "Only what altered this person")
    private val asset by whatOption("--asset", "Only what altered this asset")
    private val category by whatOption("--category", "Only what altered this category")
    private val source by whatOption("--source", "Only what one file or connection did")
    private val device by whatOption("--device", "Only one device")
    private val from by option("--from", metavar = "DATE", help = "From this day (YYYY-MM-DD)").convert { day(it) ?: fail("Not a day") }
    private val to by option("--to", metavar = "DATE", help = "To this day (YYYY-MM-DD)").convert { day(it) ?: fail("Not a day") }
    private val limit by option("--limit", help = "How many changes, or payments of one change").int().default(100)
    private val cursor by option("--cursor", help = "Continue the list from here").long()

    override fun help(context: Context): String = "List what was changed, newest first, or print one change. Nothing is undone here"

    override suspend fun run() {
        if (limit !in 1..MAX_LIMIT) throw UsageError("--limit is between 1 and $MAX_LIMIT")
        val wanted = change
        if (wanted == null) printList() else printChange(wanted)
    }

    private fun whatOption(
        name: String,
        help: String,
    ) = option(name, metavar = "NAME|ID", help = help)

    private fun day(value: String): LocalDate? = runCatching { LocalDate.parse(value) }.getOrNull()

    private suspend fun printList() {
        var next: String? = null
        val lines =
            runtime.database.use { graph ->
                val ledger = graph.ledger
                val queries = graph.changeQueries
                val read = queries.before(filter(ledger), limit + 1, cursor ?: Long.MAX_VALUE)
                val shown = read.take(limit)
                if (read.size > limit) next = shown.last().id.toString()
                lines(queries, shown)
            }
        runtime.output.emit(lines, ListSerializer(ChangeLineJson.serializer()), next) { rows ->
            table {
                header { row("Change", "When", "Device", "What", "Came of it") }
                body {
                    rows.forEach {
                        val under = listOfNotNull(it.under.ifEmpty { null }, "Undone".takeIf { _ -> it.undoneBy != null })
                        row(it.id.toString(), local(it.happenedAt), it.device, it.title, under.joinToString(" · "))
                    }
                }
            }
        }
    }

    private suspend fun lines(
        queries: ChangeQueries,
        facts: List<ChangeFacts>,
    ): List<ChangeLineJson> {
        val undone = queries.changes(facts.mapNotNull { it.undid }.distinct()).associateBy { it.id }
        return facts.map {
            val words = wording(it, it.undid?.let(undone::get))
            ChangeLineJson(it.id, it.happenedAt, it.device, words.title, words.under, it.undid, it.undoneBy)
        }
    }

    private suspend fun filter(ledger: Ledger): ChangeFilter {
        val choices = HistoryPages(ledger.database).choices()
        val what =
            listOfNotNull(
                account?.let { "--account" to it },
                person?.let { "--person" to it },
                asset?.let { "--asset" to it },
                category?.let { "--category" to it },
            )
        if (what.size > 1) throw UsageError("Give only one of ${what.joinToString { it.first }}")
        return ChangeFilter(
            mine = mine,
            cause = cause,
            device = pick("--device", device, choices.devices),
            source = pick("--source", source, choices.sources),
            entity = entity(choices),
            category = pick("--category", category, choices.categories + choices.goneCategories),
            from = from?.toString().orEmpty(),
            until = to?.plus(DatePeriod(days = 1))?.toString().orEmpty(),
        )
    }

    private fun entity(choices: HistoryChoices): Long =
        pick("--account", account, choices.accounts + choices.gone) +
            pick("--person", person, choices.people + choices.gone) +
            pick("--asset", asset, choices.assets + choices.gone)

    /** The id of what [value] names, or zero if nothing is named. */
    private fun pick(
        option: String,
        value: String?,
        picks: List<Pick>,
    ): Long {
        if (value == null) return 0
        value.toLongOrNull()?.let { return it }
        val found = picks.filter { it.name.equals(value, ignoreCase = true) }
        return when (found.size) {
            1 -> found.single().id
            0 -> throw UsageError("$option: nothing is called $value")
            else -> throw UsageError("$option: several are called $value. Give one of their ids: ${found.joinToString { "${it.id}" }}")
        }
    }

    private suspend fun printChange(id: Long) {
        val result =
            runtime.database.use { graph ->
                val ledger = graph.ledger
                val pages = ChangePages(ledger) { ChangeStamp(Clock.System.now(), Device("mm", "mm")) }
                val page = pages.change(id) ?: throw UsageError("There is no change $id")
                page.toJson(pages.made(id, limit))
            }
        runtime.output.emit(result, ChangeJson.serializer()) { shown ->
            table {
                header { row("Part", "Says") }
                body {
                    row("What", shown.title)
                    row("When", shown.facts.joinToString(" · "))
                    row("Came of it", shown.answer)
                    row("Stands", shown.standing)
                    row("Undo", shown.undo ?: shown.whyNot.ifEmpty { "Not possible" })
                    shown.links.forEach { row("Leads to", "${it.says} (change ${it.change})") }
                    shown.changed.forEach { kind -> kind.payments.forEach { row(kind.title, said(it)) } }
                    shown.gone.forEach { row("Gone", said(it)) }
                    shown.made.forEach { row("New", said(it)) }
                    if (shown.madeCount > shown.made.size) row("New", "and ${shown.madeCount - shown.made.size} more")
                    shown.accountsAndNames.forEach { row("Accounts and names", it) }
                    shown.categories.forEach { row("Categories", it) }
                    shown.decided.forEach { row("Decided", it) }
                    shown.sources.forEach { row("Source", it.name.ifEmpty { "A source that has been erased" }) }
                }
            }
        }
    }

    private fun said(payment: ChangePaymentJson): String =
        listOf(
            payment.date,
            payment.description,
            payment.amounts.joinToString { "${it.amount} ${it.asset}" },
            payment.note,
        ).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun local(happenedAt: String): String =
        Instant
            .parse(happenedAt)
            .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
            .toString()
            .take(MINUTES_SHOWN)
            .replace('T', ' ')
}

private fun PaymentRow.toJson() =
    ChangePaymentJson(transaction, day, text, exact.map { [amount, asset] -> ChangeAmountJson(amount, asset) }, note)

private fun ChangePage.toJson(made: List<PaymentRow>) =
    ChangeJson(
        change,
        title,
        facts,
        answer,
        verdict.says,
        undo,
        whyNot,
        links.map { ChangeLinkJson(it.says, it.change) },
        kinds.map { kind -> ChangedKindJson(kind.title, kind.rows.map { it.toJson() }) },
        gone.map { it.toJson() },
        this.made,
        made.map { it.toJson() },
        names.map { it.says },
        categories.map { it.says },
        decided,
        sources.map { ChangeSourceJson(it.source, it.name) },
    )
