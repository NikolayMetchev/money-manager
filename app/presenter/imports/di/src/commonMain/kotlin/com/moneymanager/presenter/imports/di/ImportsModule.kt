package com.moneymanager.presenter.imports.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.Device
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.imports.Outside
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The imports pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object ImportsModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun folderSources(
        app: AppParams,
        vault: CredentialVault,
    ): FolderSources = app.folderSources(vault)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun sourcePages(
        database: LedgerDatabase,
        folders: FolderSources,
        device: () -> Device,
    ): SourcePages = SourcePages(database, folders, device)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun outside(
        app: AppParams,
        database: LedgerDatabase,
        vault: CredentialVault,
        folders: FolderSources,
    ): Outside {
        val http by lazy(app.http)
        return Outside(vault, { http }) { device ->
            FolderScanner(database, folders.local, checkNotNull(folders.drive), device)
        }
    }

    @Provides
    @SingleIn(DatabaseScope::class)
    fun runs(
        params: DatabaseParams,
        device: () -> Device,
        outside: Outside,
    ): Runs = Runs(params.ledger, device, params.tasks, outside)
}
