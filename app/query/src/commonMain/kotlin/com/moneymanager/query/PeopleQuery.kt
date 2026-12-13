package com.moneymanager.query

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonAlias
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.PersonMerge
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.PersonAccountOwnershipReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** People joined with the accounts they own, their aliases and the merges into them that can be undone. */
class PeopleQuery(
    private val personRepository: PersonReadRepository,
    private val personAccountOwnershipRepository: PersonAccountOwnershipReadRepository,
    private val accountRepository: AccountReadRepository,
) {
    /** Every person, unfiltered. Collect this once and [filterPeople] it as the filters change. */
    fun snapshot(): Flow<List<PersonDetails>> =
        combine(
            personRepository.getAllPeople(),
            accountRepository.getAllAccounts(),
            personAccountOwnershipRepository.getAllOwnerships(),
            personRepository.getAllAliases(),
            personRepository.getReversibleMerges(),
        ) { people, accounts, ownerships, aliases, merges ->
            val accountsById = accounts.associateBy { it.id }
            val accountsByPerson = ownerships.groupBy({ it.personId }, { accountsById[it.accountId] })
            val aliasesByPerson = aliases.groupBy { it.personId }
            val mergesByPerson = merges.groupBy { it.survivingPersonId }
            people.map { person ->
                PersonDetails(
                    person = person,
                    accounts = accountsByPerson[person.id].orEmpty().filterNotNull().sortedBy { it.name.lowercase() },
                    aliases = aliasesByPerson[person.id].orEmpty(),
                    merges = mergesByPerson[person.id].orEmpty(),
                )
            }
        }
}

data class PersonDetails(
    val person: Person,
    /** By name. */
    val accounts: List<Account>,
    val aliases: List<PersonAlias>,
    /** Merges into this person that have not been undone, newest first. */
    val merges: List<PersonMerge>,
)

/**
 * The people whose name or an alias contains [name] and who own an account whose name contains [account], both
 * ignoring case and blank meaning any. [keep] is kept whatever the filters say.
 */
fun List<PersonDetails>.filterPeople(
    name: String,
    account: String,
    keep: PersonId? = null,
): List<PersonDetails> {
    val nameText = name.trim()
    val accountText = account.trim()
    return filter { details ->
        val matchesName =
            details.person.fullName.contains(nameText, ignoreCase = true) ||
                details.aliases.any { it.alias.contains(nameText, ignoreCase = true) }
        val matchesAccount = accountText.isEmpty() || details.accounts.any { it.name.contains(accountText, ignoreCase = true) }
        details.person.id == keep || (matchesName && matchesAccount)
    }
}
