package com.moneymanager.remotestorage.sync.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.scope.AppScope
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.deviceName
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CredentialBackup
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The copies of databases in the cloud. */
@ContributesTo(AppScope::class)
@BindingContainer
object CloudModule {
    @Provides
    @SingleIn(AppScope::class)
    fun providers(
        params: AppParams,
        vault: CredentialVault,
    ): RemoteStorageProviderFactory = params.cloudProviders(vault)

    @Provides
    @SingleIn(AppScope::class)
    fun cloudDatabases(
        params: AppParams,
        providers: RemoteStorageProviderFactory,
        memory: DeviceMemory,
    ): CloudDatabases = CloudDatabases(params.store, params.settings, providers, { memory.deviceName(params.deviceName) })

    @Provides
    @SingleIn(AppScope::class)
    fun credentialBackup(
        params: AppParams,
        vault: CredentialVault,
        providers: RemoteStorageProviderFactory,
    ): CredentialBackup = CredentialBackup(vault, providers, params.settings)
}
