package com.moneymanager.credentialvault.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.di.scope.AppScope
import com.moneymanager.localsettings.LocalSettings
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The credentials file of the database that is open. */
@ContributesTo(AppScope::class)
@BindingContainer
object CredentialVaultModule {
    @Provides
    @SingleIn(AppScope::class)
    fun credentialVault(
        files: VaultFiles,
        settings: LocalSettings,
    ): CredentialVault = CredentialVaultImpl(files.storage, files.path, settings)
}
