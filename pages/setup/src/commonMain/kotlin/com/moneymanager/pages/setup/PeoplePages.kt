package com.moneymanager.pages.setup

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.Edit
import com.moneymanager.core.engine.EntityKind
import com.moneymanager.core.engine.Setting
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.pages.accounts.Saving
import com.moneymanager.pages.accounts.counted
import com.moneymanager.pages.parts.Outcome

/** The list of people and the page of each. */
class PeoplePages internal constructor(
    private val database: MoneyManagerDatabase,
    stamp: () -> ChangeStamp,
) : EntityPages(Saving(database), stamp) {
    private val queries = SetupQueries(database)

    suspend fun list(): List<PersonRow> = personRows(queries.peopleToArrange())

    /** Null if there is no such person. */
    suspend fun page(id: Long): PersonPage? = queries.person(id)?.let { personPage(it, queries.defaults().currency) }

    suspend fun add(name: String): Outcome = save(Edit.Create(EntityKind.PERSON, name.trim()))

    /** The person that has [name], to open what was just added. */
    suspend fun named(name: String): Long? = queries.peopleToArrange().lastOrNull { it.name == name.trim() }?.id

    suspend fun addName(
        person: Long,
        name: String,
    ): Outcome = addFact(person, TypedFact.Name(name.trim()))

    suspend fun favourite(
        person: Long,
        favourite: Boolean,
    ): Outcome = save(Edit.Set(person, Setting.Favourite(favourite)))

    /** The accounts that can be said to be theirs. */
    suspend fun accountsToOwn(person: Long): List<Option> {
        val merged =
            database.entitiesQueries
                .activeMerges()
                .awaitAsList()
                .mapTo(mutableSetOf()) { it.entity_id }
        val theirs =
            queries
                .person(person)
                ?.accounts
                .orEmpty()
                .mapTo(mutableSetOf()) { it.account.key }
        return AccountQueries(database)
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
    ): Outcome = save(Edit.AddFacts(account, listOf(TypedFact.Owner(person))))

    /** Those that [person] can be merged with. */
    suspend fun others(person: Long): List<Option> = queries.peopleToArrange().filter { it.id != person }.map { Option(it.id, it.name) }

    /** Merges [other] into [person], after saying what moves. */
    suspend fun merge(
        person: Long,
        other: Long,
    ): Outcome {
        val staying = queries.person(person)?.name.orEmpty()
        val note =
            queries.person(other)?.let {
                "$staying gets ${counted(it.accounts.size.toLong(), "account")} and the names of ${it.name}. " +
                    "This can be undone on this page."
            }
        return saving.preview("Merge", request(Edit.Merge(other, person)), note.orEmpty())
    }
}
