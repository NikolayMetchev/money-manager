package com.moneymanager.presenter.strategy.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.strategy.EditorPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The strategy pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object StrategyModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun editorPages(
        params: DatabaseParams,
        stamp: () -> ChangeStamp,
        vault: CredentialVault,
        memory: Memory,
    ): EditorPages = EditorPages(params.ledger, stamp, vault, memory)
}
