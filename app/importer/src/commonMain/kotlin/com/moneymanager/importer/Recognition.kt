package com.moneymanager.importer

import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.PersonRecord

private const val GB_IBAN_LENGTH = 22
private const val GB_SORT_CODE_START = 8
private const val GB_ACCOUNT_NUMBER_START = 14

internal fun nameKey(name: String): String =
    name
        .trim()
        .split(' ', '\t', '\n', '\r')
        .filter { it.isNotEmpty() }
        .joinToString(" ")
        .lowercase()

internal fun AccountIdentifier.normalised(): AccountIdentifier =
    when (this) {
        is AccountIdentifier.BankAccount -> {
            copy(country = country.uppercase(), bankCode = bankCode.filterNot { it.isWhitespace() || it == '-' }, number = number.trim())
        }

        is AccountIdentifier.Iban -> {
            val compact = value.filterNot { it.isWhitespace() }.uppercase()
            if (compact.startsWith("GB") && compact.length == GB_IBAN_LENGTH) {
                AccountIdentifier
                    .BankAccount(
                        "GB",
                        compact.substring(GB_SORT_CODE_START, GB_ACCOUNT_NUMBER_START),
                        compact.substring(GB_ACCOUNT_NUMBER_START),
                    )
            } else {
                copy(value = compact)
            }
        }

        is AccountIdentifier.CardLastFour -> {
            copy(digits = digits.trim())
        }

        is AccountIdentifier.AccountNumber -> {
            copy(country = country.uppercase(), number = number.trim())
        }

        is AccountIdentifier.Other -> {
            copy(type = nameKey(type), value = value.trim())
        }
    }

internal fun AccountRecord.displayName(): String =
    names.firstNotNullOfOrNull { it.value.trim().takeIf(String::isNotEmpty) }
        ?: identifiers.firstNotNullOfOrNull { fact ->
            when (val id = fact.value.normalised()) {
                is AccountIdentifier.BankAccount -> "${id.country} ${id.bankCode} ${id.number}"
                is AccountIdentifier.Iban -> id.value
                is AccountIdentifier.Other -> id.value.takeUnless { id.shareable }
                is AccountIdentifier.CardLastFour -> null
                is AccountIdentifier.AccountNumber -> null
            }?.takeIf(String::isNotBlank)
        } ?: error("An account needs a name or a unique identifier")

/** Equal names alone cannot resolve conflicting identifiers or an ambiguous identity. */
internal fun recogniseAccount(
    reported: AccountRecord,
    known: List<AccountRecord>,
): AccountRecord? {
    val ids = reported.identifiers.map { it.value.normalised() }.toSet()
    val matches = known.filter { account -> account.identifiers.any { it.value.normalised() in ids } }
    if (matches.isNotEmpty()) return matches.singleOrNull()
    val names = reported.names.map { nameKey(it.value) }.toSet()
    return known.singleOrNull { account ->
        account.names.any { nameKey(it.value) in names } &&
            (ids.isEmpty() || account.identifiers.isEmpty())
    }
}

internal fun recognisePerson(
    reported: PersonRecord,
    known: List<PersonRecord>,
): PersonRecord? {
    val identifiers = reported.identifiers.map { it.value }.toSet()
    val candidates = known.filter { person -> person.identifiers.any { it.value in identifiers } }
    if (candidates.isNotEmpty()) return candidates.singleOrNull()
    val names = reported.names.map { nameKey(it.value) }.toSet()
    return known.singleOrNull { person -> person.names.any { nameKey(it.value) in names } }
}

/** A provider code can be resolved by an unambiguous public code but keeps its own namespace first. */
internal fun recogniseAsset(
    reported: AssetRecord,
    known: List<AssetRecord>,
): AssetRecord? {
    val identities = reported.identifiers.map { it.value }.toSet()
    val exact = known.filter { asset -> asset.identifiers.any { it.value in identities } }
    if (exact.isNotEmpty()) return exact.singleOrNull()
    val codes = identities.filterIsInstance<AssetIdentifier.ProviderCode>().map { it.code.trim().uppercase() }.toSet()
    val public =
        known.filter { asset ->
            asset.identifiers.any { it.value.publicCode() in codes }
        }
    if (public.isNotEmpty()) return public.singleOrNull()
    val names = reported.names.map { nameKey(it.value) }.toSet()
    return known.singleOrNull { asset -> asset.names.any { nameKey(it.value) in names } }
}

private fun AssetIdentifier.publicCode(): String? =
    when (this) {
        is AssetIdentifier.CurrencyCode -> code.trim().uppercase()
        is AssetIdentifier.Ticker -> value.trim().uppercase()
        else -> null
    }

internal fun AssetRecord.displayCode(): String? =
    identifiers.firstNotNullOfOrNull { it.value.publicCode() }
        ?: identifiers.firstNotNullOfOrNull { fact ->
            when (val value = fact.value) {
                is AssetIdentifier.ProviderCode -> value.code.trim().uppercase()
                is AssetIdentifier.Other -> value.value.trim()
                else -> null
            }?.takeIf(String::isNotBlank)
        }
        ?: names.firstNotNullOfOrNull { it.value.trim().takeIf(String::isNotBlank) }
