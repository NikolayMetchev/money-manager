package com.moneymanager.presenter.setup

import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.importdirectory.Change
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.Saving
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.counted
import com.moneymanager.query.SetupQueries

/** The list of people and the page of each. */
class PeoplePages internal constructor(
    ledger: Ledger,
    stamp: () -> ChangeStamp,
) : EntityPages(Saving(ledger), stamp) {
    private val database = ledger.database
    private val queries = SetupQueries(database)

    suspend fun list(): List<PersonRow> = personRows(database.repositories.people.peopleToArrange())

    /** Null if there is no such person. */
    suspend fun page(id: Long): PersonPage? =
        database.repositories.people
            .person(id)
            ?.let { personPage(it, queries.defaults().currency) }

    suspend fun add(name: String): SaveOutcome<Preview> = save(Edit.Create(EntityKind.PERSON, name.trim()))

    /** The person that has [name], to open what was just added. */
    suspend fun named(name: String): Long? =
        database.repositories.people
            .peopleToArrange()
            .lastOrNull { it.name == name.trim() }
            ?.id

    suspend fun addName(
        person: Long,
        name: String,
    ): SaveOutcome<Preview> = addFact(person, TypedFact.Name(name.trim()))

    suspend fun favourite(
        person: Long,
        favourite: Boolean,
    ): SaveOutcome<Preview> = save(Edit.Set(person, Setting.Favourite(favourite)))

    /** The accounts that can be said to be theirs. */
    suspend fun accountsToOwn(person: Long): List<Option> {
        val merged =
            queries.mergedPeople()
        val theirs =
            database.repositories.people
                .person(person)
                ?.accounts
                .orEmpty()
                .mapTo(mutableSetOf()) { it.account.key }
        return database.repositories.accounts
            .snapshot()
            .accounts
            .mapNotNull { entry ->
                val key = entry.account.key as? AccountKey.Linked ?: return@mapNotNull null
                Option(key.id, entry.account.name, entry.account.told).takeIf { key !in theirs && key.id !in merged }
            }.sortedBy { it.name.lowercase() }
    }

    /** Says that [account] is theirs. */
    suspend fun owns(
        person: Long,
        account: Long,
    ): SaveOutcome<Preview> = save(Edit.AddFacts(account, listOf(TypedFact.Owner(person))))

    suspend fun reviewOwnership(
        person: Long,
        account: Long,
    ): Change = saving.review(request(Edit.AddFacts(account, listOf(TypedFact.Owner(person)))))

    /** Those that [person] can be merged with. */
    suspend fun others(person: Long): List<Option> =
        database.repositories.people
            .peopleToArrange()
            .filter { it.id != person }
            .map { Option(it.id, it.name) }

    /** Merges [other] into [person], after saying what moves. */
    suspend fun merge(
        person: Long,
        other: Long,
    ): SaveOutcome<Preview> {
        val staying =
            database.repositories.people
                .person(person)
                ?.name
                .orEmpty()
        val note =
            database.repositories.people.person(other)?.let {
                "$staying gets ${counted(it.accounts.size.toLong(), "account")} and the names of ${it.name}. " +
                    "This can be undone on the page of $staying."
            }
        return saving.preview("Merge", request(Edit.Merge(other, person)), note.orEmpty())
    }
}
