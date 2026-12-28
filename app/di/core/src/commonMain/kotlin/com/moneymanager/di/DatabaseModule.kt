package com.moneymanager.di

import com.moneymanager.credentialvault.di.VaultFiles
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.AppScope
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.localsettings.LocalSettings
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides

/** What a front end handed over, as the bindings that the feature modules ask for. */
@ContributesTo(AppScope::class)
@BindingContainer
object AppParamsModule {
    @Provides
    fun settings(params: AppParams): LocalSettings = params.settings

    @Provides
    fun vaultFiles(params: AppParams): VaultFiles = VaultFiles(params.vaultStorage, params.vaultPath)
}

@ContributesTo(DatabaseScope::class)
@BindingContainer
object DatabaseParamsModule {
    @Provides
    fun ledger(params: DatabaseParams): Ledger = params.ledger

    @Provides
    fun database(ledger: Ledger): LedgerDatabase = ledger.database
}
