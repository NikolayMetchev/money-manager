package com.moneymanager.presenter.setup.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.database.DeviceRows
import com.moneymanager.presenter.setup.CataloguePages
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.SharingPages
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The setup pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object SetupModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun cataloguePages(
        params: DatabaseParams,
        app: AppParams,
        device: () -> Device,
    ): CataloguePages = CataloguePages(params.ledger, device, catalogue = app.catalogue)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun sharingPages(
        app: AppParams,
        database: LedgerDatabase,
        memory: Memory,
        providers: RemoteStorageProviderFactory,
    ): SharingPages = SharingPages(database, memory, app.account, providers)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun setupPages(
        params: DatabaseParams,
        app: AppParams,
        stamp: () -> ChangeStamp,
        memory: DeviceMemory,
        catalogue: CataloguePages,
        vault: CredentialVault,
        sharing: SharingPages,
        deviceRows: DeviceRows,
    ): SetupPages =
        SetupPages(
            params.ledger,
            stamp,
            memory,
            app.deviceName,
            catalogue,
            vault,
            sharing,
            deviceRows::row,
            onTextSize = params.onTextSize,
            onAppearance = params.onAppearance,
        )
}
