package com.moneymanager.importengineapi

import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.PersonIdentifier

/** What an entity is. Each kind has its own table, so a leg can only point at an account and an asset. */
enum class EntityKind { ACCOUNT, PERSON, ASSET }

/** Something a person says about an entity, which a file could have said too. So it is kept as a source. */
sealed interface TypedFact {
    data class Name(
        val name: String,
    ) : TypedFact

    data class AccountId(
        val identifier: AccountIdentifier,
    ) : TypedFact

    data class PersonId(
        val identifier: PersonIdentifier,
    ) : TypedFact

    data class AssetId(
        val identifier: AssetIdentifier,
    ) : TypedFact

    /** The person owns the account. */
    data class Owner(
        val person: Long,
    ) : TypedFact

    /** Somebody who isn't known yet owns the account: the person is created with it. */
    data class NewOwner(
        val name: String,
    ) : TypedFact

    /** How the account's statements write a payment going through it, such as `PAYPAL \*(.+)`. */
    data class Through(
        val pattern: String,
    ) : TypedFact

    /** What kind of asset it is, over what the sources say. */
    data class Kind(
        val kind: AssetKind,
    ) : TypedFact

    /** How many decimals an amount of the asset is written with, over what the sources say. */
    data class Decimals(
        val decimals: Int,
    ) : TypedFact
}

/** An identifier the entity already has, by its stored type, which an edit saves as typed. */
data class SavedIdentifier(
    val type: Long,
    val value: String,
) : TypedFact

/**
 * What an entity has only one of, which no source says, so there is nothing to overrule: setting it to nothing clears what
 * the entity itself has.
 */
sealed interface Setting {
    /** Where the account is, which decides its business days. */
    data class Location(
        val calendar: Long?,
    ) : Setting

    /** Where the fees charged to the account go. Cleared, the next fee that counts opens one again. */
    data class FeeAccount(
        val account: Long?,
    ) : Setting

    /** A detail of an account, a person or an asset, such as the branch. */
    data class Detail(
        val name: String,
        val value: String?,
    ) : Setting

    /** Whether a person's accounts matter most: the filter by person starts with them. */
    data class Favourite(
        val favourite: Boolean,
    ) : Setting
}
