package com.moneymanager.domain.repository.write

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.repository.MatchScopeReadRepository

/** Write side of [MatchScopeReadRepository]: what a match sync leaves for the next one (#1712). */
interface MatchScopeWriteRepository : MatchScopeReadRepository {
    /**
     * A match sync has looked at everything pending, with the matching configuration [fingerprint]: it matched each
     * container of [containerAccounts] with those own accounts. A [whole] sync matched every container, so any other
     * snapshot goes.
     */
    suspend fun finishMatchSync(
        fingerprint: String,
        containerAccounts: Map<String, Set<AccountId>>,
        whole: Boolean,
    )
}
