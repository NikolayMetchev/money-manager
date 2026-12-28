package com.moneymanager.domain.repository

import com.moneymanager.domain.model.setup.PersonDetail
import com.moneymanager.domain.model.setup.PersonEntry

/** Whose accounts are they, and who do we pay? */
interface PersonReadRepository {
    suspend fun people(): List<PersonEntry>

    /** Those not merged into another, favourites first, then by name, with the accounts that each owns. */
    suspend fun peopleToArrange(): List<PersonEntry>

    /** Null if there is no such person. One merged into another is that one. */
    suspend fun person(id: Long): PersonDetail?
}
