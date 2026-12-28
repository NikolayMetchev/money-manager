package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountSnapshot
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.Said
import com.moneymanager.domain.model.accounts.assetKey
import com.moneymanager.domain.model.accounts.survivor
import com.moneymanager.domain.model.setup.PersonDetail
import com.moneymanager.domain.model.setup.PersonEntry
import com.moneymanager.domain.model.setup.PersonPayment
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AssetReadRepository
import com.moneymanager.domain.repository.PersonReadRepository

class PersonReadRepositoryImpl(
    private val database: LedgerDatabase,
    private val accounts: AccountReadRepository,
    private val assets: AssetReadRepository,
) : PersonReadRepository {
    override suspend fun people(): List<PersonEntry> {
        val everyone = accounts.snapshot()
        val favourites =
            database.read.queriesQueries
                .everyPerson()
                .awaitAsList()
                .associate { it.id to it.favourite }
        val merges = accounts.merges()
        val names =
            database.read.queriesQueries
                .everyName()
                .awaitAsList()
                .groupBy({ survivor(it.entity_id, merges) }, { it.name })
        val identifiers =
            database.read.queriesQueries.everyIdentifier().awaitAsList().groupBy(
                { survivor(it.entity_id, merges) },
                EveryIdentifierMapper::map,
            )
        return everyone.people.map { person ->
            PersonEntry(
                person.id,
                person.name,
                favourites.getValue(person.id),
                everyone.accounts.filter { person in it.owners }.map { it.account },
                names[person.id].orEmpty().filter { it != person.name }.distinct(),
                identifiers[person.id].orEmpty().distinct(),
            )
        }
    }

    override suspend fun peopleToArrange(): List<PersonEntry> =
        database.transactionWithResult {
            val merged = accounts.merges().keys
            people()
                .filter { it.id !in merged }
                .sortedWith(compareByDescending<PersonEntry> { it.favourite }.thenBy { it.name.lowercase() })
        }

    override suspend fun person(id: Long): PersonDetail? = database.transactionWithResult { detail(id) }

    private suspend fun detail(id: Long): PersonDetail? {
        val members = members(accounts, id)
        val person =
            database.read.queriesQueries
                .everyPerson()
                .awaitAsList()
                .firstOrNull { it.id == members.target } ?: return null
        val snapshot = accounts.snapshot()
        val theirs =
            snapshot.accounts.filter { entry -> entry.account.key is AccountKey.Linked && entry.owners.any { it.id == members.target } }
        val [shownName, names] = names(database, members, person.name)
        return PersonDetail(
            members.target,
            person.name,
            person.favourite,
            database.read.accountPagesQueries
                .nameChosenForAccount(members.target)
                .awaitAsOne(),
            shownName,
            names,
            details(database, members.target),
            theirs,
            owned(members),
            paymentsBetween(snapshot, theirs),
            merged(database, members),
            deletable(database, members.target),
        )
    }

    /** Who says that each of the accounts is [person]'s own, by the account it is after merges. */
    private suspend fun owned(person: Members): Map<Long, Said> {
        val rows =
            database.read.accountPagesQueries
                .ownerFactsOfPerson(person.all)
                .awaitAsList()
        val merges = accounts.merges()
        val named = rows.map { it.account_id }.distinct()
        val facts = accounts.factsSaid(named)
        return rows
            .groupBy { survivor(it.account_id, merges) }
            .mapValues { [_, of] -> facts.said(of.map { it.fact_id }) }
    }

    /** Those between an account of [theirs] that isn't ours and an account that is: one for each asset of a transaction. */
    private suspend fun paymentsBetween(
        snapshot: AccountSnapshot,
        theirs: List<AccountEntry>,
    ): List<PersonPayment> {
        val others = theirs.filter { !it.own }.mapNotNull { (it.account.key as? AccountKey.Linked)?.id }.toSet()
        if (others.isEmpty()) return emptyList()
        val entries =
            snapshot.accounts
                .mapNotNull { entry -> (entry.account.key as? AccountKey.Linked)?.let { it.id to entry } }
                .toMap()
        val known = assets.assets().associateBy { it.id }
        val rows =
            others
                .chunked(IN_LIMIT)
                .flatMap {
                    database.read.queriesQueries
                        .paymentsTouching(it)
                        .awaitAsList()
                }.distinct()
        return rows
            .groupBy { it.transaction_id }
            .values
            .flatMap { legs ->
                val ours = legs.filter { entries[it.account_id]?.own == true }
                if (ours.isEmpty()) return@flatMap emptyList()
                legs
                    .filter { it.account_id in others }
                    .groupBy { assetKey(it.asset_id, it.asset) }
                    .mapNotNull { [key, moved] ->
                        val amount = moved.fold(BigDecimal.ZERO) { total, leg -> total + BigDecimal(leg.amount) }
                        if (amount.compareTo(BigDecimal.ZERO) == 0) return@mapNotNull null
                        val of = moved.first().asset_id?.let(known::get)
                        val asset =
                            AssetName(key, of?.symbol ?: moved.first().asset, of?.kind, of?.decimals?.toInt())
                        val them = entries[moved.first().account_id]?.account?.name.orEmpty()
                        val us = ours.firstNotNullOfOrNull { entries[it.account_id]?.account?.name }.orEmpty()
                        val paid = amount > BigDecimal.ZERO
                        val leg = legs.first()
                        PersonPayment(
                            leg.transaction_id,
                            leg.event_date,
                            leg.description,
                            if (paid) us else them,
                            if (paid) them else us,
                            asset,
                            amount,
                        )
                    }
            }.sortedWith(compareByDescending<PersonPayment> { it.date }.thenByDescending { it.transaction })
    }
}
