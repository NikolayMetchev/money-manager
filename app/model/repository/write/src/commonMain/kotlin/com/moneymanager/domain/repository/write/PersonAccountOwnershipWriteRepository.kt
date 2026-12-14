package com.moneymanager.domain.repository.write

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.repository.PersonAccountOwnershipReadRepository

/** A person's ownership of an account, to be created by [source]. */
data class NewOwnership(
    val personId: PersonId,
    val accountId: AccountId,
    val source: Source,
)

interface PersonAccountOwnershipWriteRepository : PersonAccountOwnershipReadRepository {
    suspend fun createOwnership(
        personId: PersonId,
        accountId: AccountId,
        source: Source,
    ): Long = createOwnerships(listOf(NewOwnership(personId, accountId, source))).single()

    /** Creates every one of [ownerships] in one database transaction, returning their ids in order. */
    suspend fun createOwnerships(ownerships: List<NewOwnership>): List<Long>

    suspend fun deleteOwnership(id: Long)

    suspend fun deleteOwnershipsByPerson(personId: PersonId)

    suspend fun deleteOwnershipsByAccount(accountId: AccountId)
}
