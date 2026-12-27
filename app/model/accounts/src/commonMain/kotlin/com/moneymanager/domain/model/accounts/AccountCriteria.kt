package com.moneymanager.domain.model.accounts

import com.moneymanager.regex.compileRegex

/**
 * Which accounts, and which of their balances, [AccountSnapshot.filter] keeps. A filter left empty matches everything; set
 * ones are combined with AND, and the values within one with OR.
 *
 * @property assets keep accounts holding any of these, and list only those balances.
 * @property includeComparison also list the accounts that comparison sources keep, which hold no money of ours.
 * @property nonZeroOnly drop zero balances, and then accounts left with none.
 */
data class AccountCriteria(
    val owners: Set<OwnerRef> = emptySet(),
    val name: NameMatch? = null,
    val assets: Set<AssetRef> = emptySet(),
    val includeComparison: Boolean = false,
    val nonZeroOnly: Boolean = false,
)

/** A person, by id or by full name (ignoring case), which must be one person's. */
sealed interface OwnerRef {
    data class Id(
        val id: Long,
    ) : OwnerRef

    data class Name(
        val name: String,
    ) : OwnerRef
}

/** An asset, by key or by symbol (ignoring case; a symbol that several share means all of them). */
sealed interface AssetRef {
    data class Key(
        val key: AssetKey,
    ) : AssetRef

    data class Symbol(
        val symbol: String,
    ) : AssetRef
}

/** One account, by key or by a name that matches exactly one. */
sealed interface AccountRef {
    data class Key(
        val key: AccountKey,
    ) : AccountRef

    data class Name(
        val match: NameMatch,
    ) : AccountRef
}

/** How a name is matched. Both forms ignore case and match anywhere in the name. */
sealed interface NameMatch {
    val text: String

    fun matches(name: String): Boolean

    /** As typed into a search box: a pattern's special characters mean themselves. */
    data class Substring(
        override val text: String,
    ) : NameMatch {
        override fun matches(name: String): Boolean = name.contains(text, ignoreCase = true)
    }

    /** A regular expression, compiled at once so that a bad one fails where it is typed. */
    class Pattern(
        val pattern: String,
    ) : NameMatch {
        private val regex = compileRegex(pattern, RegexOption.IGNORE_CASE)

        override val text: String get() = pattern

        override fun matches(name: String): Boolean = regex.containsMatchIn(name)

        override fun equals(other: Any?): Boolean = other is Pattern && other.pattern == pattern

        override fun hashCode(): Int = pattern.hashCode()

        override fun toString(): String = "Pattern($pattern)"
    }
}

/** A reference that names nobody, or several; the message says which. */
sealed class UnresolvedReferenceException(
    message: String,
) : IllegalArgumentException(message)

class UnknownOwnerException(
    val name: String,
) : UnresolvedReferenceException("No person is named '$name'")

class AmbiguousOwnerException(
    val name: String,
    val candidates: List<PersonName>,
) : UnresolvedReferenceException(
        "Several people are named '$name': ${candidates.joinToString { "${it.name} (id ${it.id})" }}",
    )

class UnknownAccountException(
    ref: AccountRef,
) : UnresolvedReferenceException(
        when (ref) {
            is AccountRef.Key -> "No account is ${ref.key}"
            is AccountRef.Name -> "No account matches '${ref.match.text}'"
        },
    )

class AmbiguousAccountException(
    ref: AccountRef.Name,
    val candidates: List<AccountName>,
) : UnresolvedReferenceException(
        "Several accounts match '${ref.match.text}': " +
            candidates.joinToString { candidate ->
                val key = candidate.key
                if (key is AccountKey.Linked) "${candidate.name} (id ${key.id})" else candidate.name
            },
    )
