package com.moneymanager.cli

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.mordant.table.table
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.di.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.headline
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.query.CheckQueries
import com.moneymanager.query.ToDoQueries
import com.moneymanager.reconciliation.ComparedLeg
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant

/** The first page of Checks: each thing that was compared. [says] is how it differs, and is empty if it agrees. */
@Serializable
internal data class ChecksJson(
    val says: String,
    val balances: List<CheckLineJson>,
    val uncheckedAccounts: Int,
    val comparisons: List<CheckLineJson>,
    val pay: List<CheckLineJson>,
)

@Serializable
internal data class CheckLineJson(
    val title: String,
    val about: String,
    val says: String,
)

@Serializable
internal data class AccountChecksJson(
    val account: AccountNameJson,
    val checks: List<AssetBreaksJson>,
)

/** The statement balances of one asset, with the places where they stop agreeing. */
@Serializable
internal data class AssetBreaksJson(
    val asset: String,
    val breaks: List<BreakJson>,
)

/** Between [from] and [to] the difference changed by [change]: what they say less what we have. */
@Serializable
internal data class BreakJson(
    val from: String,
    val to: String,
    val change: String,
    val findings: List<String>,
)

@Serializable
internal data class ComparisonDiffJson(
    val comparison: String,
    val onlyTheirs: List<DifferingJson>,
    val onlyOurs: List<DifferingJson>,
)

@Serializable
internal data class DifferingJson(
    val date: String,
    val account: String,
    val asset: String,
    val amount: String,
    val description: String,
)

internal class ChecksCommand : SuspendingCliktCommand(name = "checks") {
    private val runtime by requireObject<CliRuntime>()
    private val account by accountRefOption()
    private val comparison by option("--comparison", metavar = "NAME", help = "Print what only one side of this comparison has")

    override fun help(context: Context): String = "Show what doesn't agree. A difference isn't an error: it exits 0"

    override suspend fun run() {
        if (account != null && comparison != null) throw UsageError("Give --account or --comparison, not both")
        val named = comparison
        val wanted = account
        when {
            named != null -> printComparison(named)
            wanted != null -> printAccount()
            else -> printAll()
        }
    }

    private suspend fun printAll() {
        val checks =
            runtime.database.use { ledger ->
                val pages = pages(ledger)
                val balances = pages.balances(emptySet())
                val comparisons = pages.comparisons(emptySet())
                val pay = pages.totals()
                val parts = listOf(balances.part, comparisons, pay)
                val [first, second, third] = parts.map { part -> part.lines.map { CheckLineJson(it.title, it.about, it.says) } }
                ChecksJson(headline(parts), first, balances.unchecked, second, third)
            }
        runtime.output.emit(checks, ChecksJson.serializer()) { result ->
            table {
                header { row("Checked", "About", "Differs") }
                body {
                    (result.balances + result.comparisons + result.pay).forEach { row(it.title, it.about, it.says) }
                }
                captionBottom(result.says)
            }
        }
    }

    private suspend fun printAccount() {
        val result =
            runtime.database.use { ledger ->
                val entry =
                    resolvingNames {
                        ledger.database.repositories.accounts
                            .snapshot()
                            .resolveAccount(checkNotNull(account))
                    }
                val id = (entry.account.key as? AccountKey.Linked)?.id ?: throw UsageError("No statement is of this account")
                val queries = CheckQueries(ledger.database)
                val pages = pages(ledger)
                val checks =
                    queries.statementBalances().filter { it.accountId == id }.map { check ->
                        val page = pages.balance(BalanceCheckRef(id, check.account, check.asset))
                        // The page lists the newest first.
                        val findings = page?.breaks?.asReversed().orEmpty()
                        AssetBreaksJson(
                            check.asset,
                            check.breaks.mapIndexed { index, broken ->
                                BreakJson(
                                    day(broken.after.time),
                                    day(broken.at.time),
                                    broken.change.toString(),
                                    findings
                                        .getOrNull(index)
                                        ?.findings
                                        .orEmpty()
                                        .map { it.says },
                                )
                            },
                        )
                    }
                AccountChecksJson(AccountNameJson(id, entry.account.name), checks)
            }
        runtime.output.emit(result, AccountChecksJson.serializer()) { checked ->
            table {
                header { row("Asset", "Between", "Changed by", "What it could be") }
                body {
                    checked.checks.forEach { check ->
                        check.breaks.forEach {
                            row(check.asset, "${it.from} and ${it.to}", it.change, it.findings.joinToString("\n"))
                        }
                    }
                }
            }
        }
    }

    private suspend fun printComparison(name: String) {
        val result =
            runtime.database.use { ledger ->
                val queries = CheckQueries(ledger.database)
                val names = queries.comparisons()
                if (name !in names) throw UsageError("No comparison is called $name. There is: ${names.joinToString().ifEmpty { "none" }}")
                differences(ledger.database, queries, name)
            }
        runtime.output.emit(result, ComparisonDiffJson.serializer()) { compared ->
            table {
                header { row("Only", "Date", "Account", "Amount", "Description") }
                body {
                    listOf("They have" to compared.onlyTheirs, "We have" to compared.onlyOurs).forEach { [who, lines] ->
                        lines.forEach { row(who, it.date, it.account, "${it.amount} ${it.asset}", it.description) }
                    }
                }
            }
        }
    }

    private suspend fun differences(
        database: LedgerDatabase,
        queries: CheckQueries,
        name: String,
    ): ComparisonDiffJson {
        val compared = queries.comparison(name).compared
        val accounts =
            database.read.queriesQueries
                .allAccountNames()
                .awaitAsList()
                .associate { it.id to it.name }
        val assets =
            database.repositories.assets
                .assets()
                .associate { it.id to it.symbol }

        fun line(
            leg: ComparedLeg,
            description: String,
        ) = DifferingJson(day(leg.time), accounts[leg.group].orEmpty(), assets[leg.asset].orEmpty(), leg.amount.toString(), description)

        val theirs = compared.onlyTheirs.sortedBy { it.time }
        val words = ToDoQueries(database).records(theirs.map { it.movement }.distinct()).associateBy { it.id }
        val ours = compared.onlyOurs.sortedBy { it.time }
        val legs = queries.legs(ours.map { it.id }).associateBy { it.id }
        return ComparisonDiffJson(
            name,
            theirs.map { line(it, words[it.movement]?.description.orEmpty()) },
            ours.map { line(it, legs[it.id]?.description.orEmpty()) },
        )
    }

    /** The pages only read here, so the stamp of a change is never asked for. */
    private fun pages(ledger: Ledger) = ChecksPages(ledger) { ChangeStamp(Clock.System.now(), Device("mm", "mm")) }

    private fun day(at: Instant): String = at.toLocalDateTime(TimeZone.UTC).date.toString()
}
