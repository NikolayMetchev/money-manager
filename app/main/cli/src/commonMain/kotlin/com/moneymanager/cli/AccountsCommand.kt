package com.moneymanager.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.mordant.rendering.TextAlign
import com.github.ajalt.mordant.table.table
import com.moneymanager.database.di.repositories
import com.moneymanager.domain.model.accounts.AccountCriteria
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.Identifier
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
internal data class AccountJson(
    val id: Long?,
    val name: String,
    /** The comparison source that keeps this account, or null for one of the ledger's. */
    val comparison: String?,
    val own: Boolean,
    val owners: List<PersonNameJson>,
    val otherNames: List<String>,
    val identifiers: List<IdentifierJson>,
    val balances: List<BalanceJson>,
    val onlyUncounted: Boolean,
    val feeAccount: AccountNameJson?,
    val location: String?,
)

@Serializable
internal data class PersonNameJson(
    val id: Long,
    val name: String,
)

@Serializable
internal data class IdentifierJson(
    val type: String,
    val value: String,
)

@Serializable
internal data class BalanceJson(
    val assetId: Long?,
    val asset: String,
    val amount: String,
)

/** One account's balance in one asset: the balances of [AccountJson], a row for each. */
@Serializable
internal data class AccountBalanceJson(
    val accountId: Long?,
    val account: String,
    val comparison: String?,
    val assetId: Long?,
    val asset: String,
    val amount: String,
)

internal fun Identifier.toJson() = IdentifierJson(type, value)

internal fun AccountEntry.toJson() =
    AccountJson(
        id = account.key.id,
        name = account.name,
        comparison = comparison,
        own = own,
        owners = owners.map { PersonNameJson(it.id, it.name) },
        otherNames = otherNames,
        identifiers = identifiers.map { it.toJson() },
        balances = balances.map { BalanceJson(it.asset.key.id, it.asset.symbol, it.value.toString()) },
        onlyUncounted = onlyUncounted,
        feeAccount = feeAccount?.toJson(),
        location = location,
    )

private fun String.withComparison(comparison: String?): String = if (comparison == null) this else "$this ($comparison)"

internal class AccountsCommand : SuspendingCliktCommand(name = "accounts") {
    private val runtime by requireObject<CliRuntime>()
    private val owners by ownerOption()
    private val account by accountNameOption()
    private val includeComparison by includeComparisonOption()

    override fun help(context: Context): String = "List accounts with their owners and balances"

    override suspend fun run() {
        val criteria = AccountCriteria(owners = owners.toSet(), name = account, includeComparison = includeComparison)
        val accounts =
            runtime.database.use { ledger ->
                val snapshot =
                    ledger.database.repositories.accounts
                        .snapshot()
                resolvingNames { snapshot.filter(criteria) }.map { it.toJson() }
            }
        runtime.output.emit(accounts, ListSerializer(AccountJson.serializer())) { rows ->
            table {
                header { row("Id", "Name", "Owners", "Balances") }
                body {
                    rows.forEach { account ->
                        row(
                            account.id?.toString().orEmpty(),
                            account.name.withComparison(account.comparison),
                            account.owners.joinToString { it.name },
                            account.balances.joinToString("\n") { "${it.amount} ${it.asset}" },
                        )
                    }
                }
            }
        }
    }
}

internal class BalancesCommand : SuspendingCliktCommand(name = "balances") {
    private val runtime by requireObject<CliRuntime>()
    private val owners by ownerOption()
    private val account by accountNameOption()
    private val assets by assetsOption()
    private val includeComparison by includeComparisonOption()
    private val nonZero by option("--non-zero", help = "Leave out zero balances").flag()

    override fun help(context: Context): String = "List balances, one row per account and asset"

    override suspend fun run() {
        val criteria =
            AccountCriteria(
                owners = owners.toSet(),
                name = account,
                assets = assets.toSet(),
                includeComparison = includeComparison,
                nonZeroOnly = nonZero,
            )
        val balances =
            runtime.database.use { ledger ->
                val snapshot =
                    ledger.database.repositories.accounts
                        .snapshot()
                resolvingNames { snapshot.filter(criteria) }.flatMap { entry ->
                    entry.balances.map {
                        AccountBalanceJson(
                            entry.account.key.id,
                            entry.account.name,
                            entry.comparison,
                            it.asset.key.id,
                            it.asset.symbol,
                            it.value.toString(),
                        )
                    }
                }
            }
        runtime.output.emit(balances, ListSerializer(AccountBalanceJson.serializer())) { rows ->
            table {
                column(2) { align = TextAlign.RIGHT }
                header { row("Account", "Asset", "Amount") }
                body { rows.forEach { row(it.account.withComparison(it.comparison), it.asset, it.amount) } }
            }
        }
    }
}
