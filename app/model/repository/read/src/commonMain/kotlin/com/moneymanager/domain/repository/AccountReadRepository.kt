package com.moneymanager.domain.repository

import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountPeriod
import com.moneymanager.domain.model.accounts.AccountSnapshot
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.FactsSaid
import com.moneymanager.domain.model.accounts.PeriodLength

/** The Accounts place: what do I have, and where? */
interface AccountReadRepository {
    suspend fun snapshot(): AccountSnapshot

    /** One account, as [snapshot] gives it, without reading what the others hold. Null if there is no such account. */
    suspend fun account(id: Long): AccountEntry?

    /** What [account] had in each day, month or year that it moved something in, oldest first, in each asset or in [asset]. */
    suspend fun periods(
        account: AccountKey,
        by: PeriodLength,
        asset: AssetKey? = null,
    ): List<AccountPeriod>

    /**
     * The accounts that are ours (accounts.md, "Which accounts are ours"): those with a statement of their own, those that a
     * person said the owner of, and those owned by a favourite or by somebody who also owns one with a statement. A payment
     * that names a friend doesn't make the friend's account ours, though it says who owns it.
     */
    suspend fun ownAccounts(): Set<Long>

    /** [ownAccounts] of these accounts only, without reading every statement. */
    suspend fun ownAccountsAmong(accounts: Set<Long>): Set<Long>

    /**
     * Who owns each account. Ownership is kept of the account and the person that sources spoke of, and either may have been
     * merged since, so ask here. An account is found by its own id and by those merged into it, as a line can still name one
     * of them. The people are as they are after merges.
     */
    suspend fun owners(): Map<Long, Set<Long>>

    /** The accounts that any of these people own. */
    suspend fun accountsOwnedBy(people: Set<Long>): Set<Long>

    /** What each entity that was merged into another is now part of. */
    suspend fun merges(): Map<Long, Long>

    /** IDs as named by their own statements, before following account merges. */
    suspend fun statementAccounts(): Set<Long>

    /**
     * What tells each account that shares its name with another from those others. An account that has the name alone isn't
     * in the answer. It is worked out in one place, so that rows, pickers and commands say the same.
     */
    suspend fun toldApart(): Map<Long, String>

    /** Who says each fact of these entities. */
    suspend fun factsSaid(entities: List<Long>): FactsSaid
}
