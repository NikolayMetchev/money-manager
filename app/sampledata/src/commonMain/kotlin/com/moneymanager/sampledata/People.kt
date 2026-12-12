package com.moneymanager.sampledata

import com.moneymanager.domain.model.Source
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportOwnershipIntent
import com.moneymanager.importengineapi.ImportPersonIntent
import com.moneymanager.importengineapi.LocalAccountKey
import com.moneymanager.importengineapi.LocalPersonKey
import com.moneymanager.importengineapi.PersonMatchKey
import com.moneymanager.importengineapi.normalizeNameKey
import kotlin.random.Random

internal fun buildPeopleIntents(source: Source): List<ImportPersonIntent> {
    val peopleNames =
        listOf(
            Triple("John", "Michael", "Doe"),
            Triple("Jane", "Elizabeth", "Smith"),
            Triple("Alice", null, "Johnson"),
            Triple("Bob", "James", "Wilson"),
            Triple("Charlie", null, "Brown"),
            Triple("Diana", "Marie", "Prince"),
            Triple("Eve", "Ann", null),
            Triple("Frank", null, "Castle"),
            Triple("Grace", "Lynn", "Harper"),
            Triple("Henry", "David", "Ford"),
        )

    return peopleNames.mapIndexed { index, [firstName, middleName, lastName] ->
        val fullName = listOfNotNull(firstName, middleName, lastName).joinToString(" ")
        ImportPersonIntent(
            key = LocalPersonKey("person-$index"),
            match = PersonMatchKey.ByNameKey(normalizeNameKey(fullName)),
            firstName = firstName,
            middleName = middleName,
            lastName = lastName,
            source = source,
        )
    }
}

/** Most accounts have one owner; some are joint (two owners). */
internal fun buildOwnershipIntents(
    accountKeys: List<LocalAccountKey>,
    people: List<ImportPersonIntent>,
    random: Random,
    source: Source,
): List<ImportOwnershipIntent> =
    accountKeys.flatMap { accountKey ->
        val ownerCount = if (random.nextDouble() < 0.15) 2 else 1
        people.shuffled(random).take(ownerCount).map { person ->
            ImportOwnershipIntent(
                personKey = person.key,
                account = AccountRef.Local(accountKey),
                source = source,
            )
        }
    }
