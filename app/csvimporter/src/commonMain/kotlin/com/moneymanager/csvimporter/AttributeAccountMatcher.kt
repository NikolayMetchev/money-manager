package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AccountAttribute
import com.moneymanager.domain.model.AccountId
import com.moneymanager.regex.PortableRegex
import com.moneymanager.regex.compileRegex
import com.moneymanager.regex.escapeRegex

/**
 * Resolves a CSV value to the account whose account-attribute pattern matches it. Built from the
 * account attributes of one type (e.g. `card-last4`): each attribute value is split into
 * whitespace/comma-separated tokens, and every token is compiled to a case-insensitive [Regex].
 * A value matches an account when any of that account's tokens is [Regex.containsMatchIn] it. The
 * match wins only when it is unambiguous — a value claimed by more than one account resolves to null
 * so the row imports normally instead of reconciling to the wrong account. Mirrors the persisted
 * `AccountMapping` router's regex semantics, but the patterns live on the accounts.
 *
 * A last-4 like "7721" is just a trivial regex, so existing `card-last4` attributes keep working; use
 * `\s` for a literal space in a pattern, since spaces separate tokens.
 *
 * Attribute values are free text a user or an importer may have written without regex intent (a raw
 * card descriptor like `crv*revolut**4647*`), so a token that isn't a valid regex is matched
 * literally rather than failing the whole import.
 */
class AttributeAccountMatcher private constructor(
    private val patterns: List<Pair<PortableRegex, AccountId>>,
    private val tokens: Map<AccountId, Set<String>>,
) {
    /** Every account's tokens in one canonical string: equal exactly when two matchers match alike. */
    val fingerprint: String =
        tokens.entries
            .sortedBy { it.key.id }
            .joinToString(";") { [accountId, values] -> "${accountId.id}=${values.sorted().joinToString(",")}" }

    /** The single account whose pattern matches [value], or null when none or more than one does. */
    fun match(value: String): AccountId? = matchingAccounts(value).singleOrNull()

    /** True when more than one account's pattern matches [value], which is why [match] declines it. */
    fun matchesSeveral(value: String): Boolean = matchingAccounts(value).size > 1

    /**
     * True when [accountId] holds [value] itself as a token (case-insensitively), not merely a pattern that
     * matches it: only then can the value be taken off that account without touching its other matches.
     */
    fun holdsToken(
        accountId: AccountId,
        value: String,
    ): Boolean = tokens[accountId].orEmpty().any { it.equals(value.trim(), ignoreCase = true) }

    /**
     * The accounts holding [value] itself as a token: an exact lookup, for values that aren't patterns. Case counts, as
     * it does for the import engine's own identifier lookup (`AccountMatchKey.ByExternalId`).
     */
    fun holders(value: String): Set<AccountId> = tokens.filterValues { value in it }.keys

    /** This matcher, with [values] (account to attribute value) added. */
    fun plus(values: List<Pair<AccountId, String>>): AttributeAccountMatcher {
        val added = of(values)
        return AttributeAccountMatcher(
            patterns + added.patterns,
            (tokens.keys + added.tokens.keys).associateWith { tokens[it].orEmpty() + added.tokens[it].orEmpty() },
        )
    }

    private fun matchingAccounts(value: String): Set<AccountId> =
        patterns.mapNotNull { [regex, accountId] -> accountId.takeIf { regex.containsMatchIn(value) } }.toSet()

    companion object {
        /** Splits an attribute value into its individual pattern tokens (whitespace/comma-separated). */
        private val TOKEN_DELIMITER = Regex("[\\s,]+")

        fun from(attributes: List<AccountAttribute>): AttributeAccountMatcher = of(attributes.map { it.accountId to it.value })

        /** A matcher over attribute [values] (each account with one attribute value), as [from] reads them from attributes. */
        fun of(values: List<Pair<AccountId, String>>): AttributeAccountMatcher {
            val tokens = values.map { [accountId, value] -> accountId to attributeTokens(value) }
            return AttributeAccountMatcher(
                tokens.flatMap { [accountId, accountTokens] -> accountTokens.map { compileToken(it) to accountId } },
                tokens.groupBy({ it.first }, { it.second }).mapValues { [_, lists] -> lists.flatten().toSet() },
            )
        }

        private fun attributeTokens(value: String): List<String> = value.split(TOKEN_DELIMITER).map { it.trim() }.filter { it.isNotEmpty() }

        /** Compiles a token as a regex, falling back to a literal match when it isn't valid regex syntax. */
        private fun compileToken(token: String): PortableRegex =
            runCatching { compileRegex(token, RegexOption.IGNORE_CASE) }
                .getOrElse { compileRegex(escapeRegex(token), RegexOption.IGNORE_CASE) }

        /** Builds a registry keyed by attribute-type name from a mixed list of account attributes. */
        fun registry(attributes: List<AccountAttribute>): Map<String, AttributeAccountMatcher> =
            attributes.groupBy { it.attributeType.name }.mapValues { [_, attrs] -> from(attrs) }
    }
}

/** This [AttributeAccountMatcher.registry] with [values] (attribute type name to account and value) added. */
fun Map<String, AttributeAccountMatcher>.plusValues(
    values: List<Pair<String, Pair<AccountId, String>>>,
): Map<String, AttributeAccountMatcher> =
    this +
        values.groupBy({ it.first }, { it.second }).mapValues { [type, added] ->
            this[type]?.plus(added) ?: AttributeAccountMatcher.of(added)
        }
