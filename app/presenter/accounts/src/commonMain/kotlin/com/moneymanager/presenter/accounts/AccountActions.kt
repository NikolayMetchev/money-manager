package com.moneymanager.presenter.accounts

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.accountWithIdentifier
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.figure
import com.moneymanager.query.MAX_PAGE_ROWS
import com.moneymanager.query.TransactionFilter
import kotlinx.coroutines.withContext

// What more an account's pages read and ask, beside the class that keeps the queries.

/** What is unexplained on [name], by what is missing. */
suspend fun AccountsPages.unexplained(name: String): Unexplained =
    withContext(ioDispatcher) {
        val legs =
            database.read.accountPagesQueries
                .unlinkedCountedLegs(name)
                .awaitAsList()
        val records =
            database.read.accountPagesQueries
                .recordsOnUnlinkedAccount(name)
                .awaitAsList()
                .groupBy({ it.transaction_id }, { it.record_id })
        val assets =
            database.repositories.assets
                .assets()
                .associateBy { it.id }

        // An amount that went to the unknown account is money that went, and one that came from it is money that came.
        fun sum(went: Boolean): List<Figure> =
            legs
                .map { it to BigDecimal(it.amount) }
                .filter { [_, amount] -> (amount > BigDecimal.ZERO) == went }
                .groupBy({ [leg, _] -> leg.asset_id to leg.asset }, { it.second.abs() })
                .map { [key, amounts] ->
                    val asset = key.first?.let(assets::get)
                    figure(
                        amounts.fold(BigDecimal.ZERO, BigDecimal::plus),
                        asset?.symbol ?: key.second,
                        asset?.decimals?.toInt() ?: 0,
                        Signs.NONE,
                    )
                }
        val payments = legs.mapTo(mutableSetOf()) { it.transaction_id }
        val questions = toDo.linesAbout(payments.flatMapTo(mutableSetOf()) { records[it].orEmpty() })
        val left = payments.toMutableSet()
        val groups =
            questions.mapNotNull { [line, about] ->
                val settled = left.filterTo(mutableSetOf()) { payment -> records[payment].orEmpty().any { it in about } }
                left -= settled
                Explaining(line.title, settled.size, line.ref).takeIf { settled.isNotEmpty() }
            }
        val rest = listOfNotNull(Explaining("Nothing more is known", left.size, null).takeIf { left.isNotEmpty() })
        Unexplained(payments.size, sum(went = false), sum(went = true), groups + rest)
    }

/** The payments of others that went through [account], the newest first. Null if there is no such account. */
suspend fun AccountsPages.through(account: Long): ThroughPage? {
    val entry = accounts.account(account) ?: return null
    return ThroughPage(
        "Through ${entry.account.name}",
        transactions.through(account).map(::throughLine),
        throughCount(account),
    )
}

internal suspend fun AccountsPages.throughCount(account: Long): Int =
    database.read.accountPagesQueries
        .transactionsThroughAccount(account)
        .awaitAsList()
        .size

/** The account, other than [account], that has the number of [fact], if only one account can have it. */
suspend fun AccountsPages.holder(
    account: Long,
    fact: TypedFact,
): Choice? {
    val identifier = (fact as? TypedFact.AccountId)?.identifier ?: return null
    val other = database.accountWithIdentifier(identifier, account) ?: return null
    val entry = accounts.account(other) ?: return null
    return Choice(other, entry.account.name, entry.account.told, entry.own)
}

/** Takes a name or a number from [from] and gives it to [to]: every payment that says it then moves with it. */
suspend fun AccountsPages.move(
    from: Long,
    to: Long,
    fact: TypedFact,
): SaveOutcome<Preview> {
    // A name that a person adds is the one shown from then on, which moving it doesn't ask for.
    val shown = (fact as? TypedFact.Name)?.let { accounts.account(to)?.account?.name }
    val edits =
        listOfNotNull(
            Edit.RemoveFact(from, fact),
            Edit.AddFacts(to, listOf(fact)),
            shown?.let { Edit.Rename(to, it) },
        )
    return preview("Move it", ImportRequest(time = stamp(), edits = edits), "This can be undone in About.")
}

/** What [pattern] does, of the names that have been met. */
suspend fun AccountsPages.examples(
    account: Long,
    pattern: String,
    through: Boolean,
): PatternExamples {
    val linked =
        database.read.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .associate { it.id to it.name }
    val names =
        database.read.accountPagesQueries
            .everyAccountName()
            .awaitAsList()
            // Money goes through this account only for what its own payments say.
            .filter { !through || it.entity_id == account }
            .mapNotNull { row -> linked[row.entity_id]?.let { row.name to it } }
            .distinct()
    return patternExamples(pattern, names, through)
}

/** Removes what a person added for before the first file. */
suspend fun AccountsPages.removeTyped(source: SourceKey): SaveOutcome<Preview> =
    preview("Remove what you added", ImportRequest(time = stamp(), sourceChanges = mapOf(source to SourceChange.REMOVE)))

/** What a person typed between [account] and before its first file. */
internal suspend fun AccountsPages.typedOpenings(
    account: Long,
    before: Long,
): List<TypedOpening> =
    transactions
        .page(TransactionFilter(AccountKey.Linked(before)), MAX_PAGE_ROWS)
        .rows
        .filter { row -> row.legs.any { it.account.key == AccountKey.Linked(account) } && row.voidReason == null }
        .mapNotNull { row ->
            val asset =
                row.legs
                    .first { it.account.key == AccountKey.Linked(account) }
                    .asset.key
            details
                .transaction(row.id)
                ?.typed
                ?.firstNotNullOfOrNull { it.content.key }
                ?.let { TypedOpening(asset, it) }
        }
