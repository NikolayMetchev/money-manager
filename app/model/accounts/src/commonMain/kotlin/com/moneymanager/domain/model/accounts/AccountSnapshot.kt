package com.moneymanager.domain.model.accounts

import com.moneymanager.bigdecimal.BigDecimal

data class PersonName(
    val id: Long,
    val name: String,
)

data class Identifier(
    val type: String,
    val value: String,
)

data class AccountEntry(
    val account: AccountName,
    val owners: List<PersonName> = emptyList(),
    val otherNames: List<String> = emptyList(),
    val identifiers: List<Identifier> = emptyList(),
    /** One for each asset the account has had an amount in that counts, zero ones too. */
    val balances: List<Amount> = emptyList(),
    /** It has an owner, or a statement of its own: one of ours rather than someone we only pay. */
    val own: Boolean = false,
    /** The comparison source that keeps this account, for one that isn't ours at all. */
    val comparison: String? = null,
    /** It has amounts, but none that counts, so it shows no balance. */
    val onlyUncounted: Boolean = false,
    val feeAccount: AccountName? = null,
    val location: String? = null,
    val firstDate: String? = null,
    val lastDate: String? = null,
    /** The transactions that moved something in it and happened. */
    val payments: Long = 0,
    /** Only a person describes it and nothing needs it. */
    val deletable: Boolean = false,
)

/** Every account. Read once, and [filter] it as the criteria change. */
data class AccountSnapshot(
    val accounts: List<AccountEntry>,
    val people: List<PersonName> = emptyList(),
) {
    /** Assets at least one account has a balance in, by symbol. */
    val availableAssets: List<AssetName> by lazy {
        accounts
            .flatMap { it.balances }
            .map { it.asset }
            .distinctBy { it.key }
            .sortedBy { it.symbol }
    }

    val comparisonAccountCount: Int by lazy { accounts.count { it.comparison != null } }

    /**
     * The accounts [criteria] keeps, in their order, each listing only the balances it keeps.
     *
     * @throws UnknownOwnerException if an owner's name is nobody's
     * @throws AmbiguousOwnerException if it is several people's
     */
    fun filter(criteria: AccountCriteria): List<AccountEntry> {
        val ownerIds = criteria.owners.mapTo(mutableSetOf(), ::resolveOwner)
        val assetKeys = criteria.assets.flatMapTo(mutableSetOf(), ::resolveAssets)
        return accounts.mapNotNull { entry ->
            val balances =
                entry.balances.filter {
                    (criteria.assets.isEmpty() || it.asset.key in assetKeys) &&
                        !(criteria.nonZeroOnly && it.value.compareTo(BigDecimal.ZERO) == 0)
                }
            entry.copy(balances = balances).takeIf {
                (criteria.includeComparison || entry.comparison == null) &&
                    (criteria.name == null || entry.matches(criteria.name)) &&
                    (ownerIds.isEmpty() || entry.owners.any { owner -> owner.id in ownerIds }) &&
                    ((criteria.assets.isEmpty() && !criteria.nonZeroOnly) || balances.isNotEmpty())
            }
        }
    }

    /**
     * The one account [ref] names. A name only finds a comparison source's account with [includeComparison]; a key finds it
     * either way. A name that is exactly one account's wins over those it is only part of, and the name an account is shown
     * by wins over an older one of another.
     *
     * @throws UnknownAccountException if [ref] names no account
     * @throws AmbiguousAccountException if a name matches several
     */
    fun resolveAccount(
        ref: AccountRef,
        includeComparison: Boolean = false,
    ): AccountEntry =
        when (ref) {
            is AccountRef.Key -> {
                accounts.firstOrNull { it.account.key == ref.key } ?: throw UnknownAccountException(ref)
            }

            is AccountRef.Name -> {
                val matches = accounts.filter { (includeComparison || it.comparison == null) && it.matches(ref.match) }
                val text = ref.match.text
                matches.singleOrNull()
                    ?: matches.singleOrNull { it.account.name.equals(text, ignoreCase = true) }
                    ?: matches.singleOrNull { entry -> entry.otherNames.any { it.equals(text, ignoreCase = true) } }
                    ?: throw if (matches.isEmpty()) {
                        UnknownAccountException(ref)
                    } else {
                        AmbiguousAccountException(ref, matches.map { it.account })
                    }
            }
        }

    private fun AccountEntry.matches(match: NameMatch): Boolean = match.matches(account.name) || otherNames.any(match::matches)

    private fun resolveOwner(ref: OwnerRef): Long =
        when (ref) {
            is OwnerRef.Id -> {
                ref.id
            }

            is OwnerRef.Name -> {
                val matches = people.filter { it.name.equals(ref.name.trim(), ignoreCase = true) }
                when (matches.size) {
                    0 -> throw UnknownOwnerException(ref.name)
                    1 -> matches.single().id
                    else -> throw AmbiguousOwnerException(ref.name, matches)
                }
            }
        }

    private fun resolveAssets(ref: AssetRef): List<AssetKey> =
        when (ref) {
            is AssetRef.Key -> listOf(ref.key)
            is AssetRef.Symbol -> availableAssets.filter { it.symbol.equals(ref.symbol, ignoreCase = true) }.map { it.key }
        }
}
