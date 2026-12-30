package com.moneymanager.presenter.database.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.database.CredentialsPages
import com.moneymanager.presenter.database.DatabasePages
import com.moneymanager.presenter.database.DatabasesPages
import com.moneymanager.presenter.database.DeviceRows
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CredentialBackup
import com.moneymanager.session.Databases
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The database pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object DatabaseModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun databasePages(
        params: DatabaseParams,
        app: AppParams,
        memory: Memory,
        ownCheck: OwnCheck,
        cloud: CloudPages,
    ): DatabasePages = DatabasePages(params.ledger, memory, ownCheck, cloud, app.account, app.ownAccount)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun databasesPages(
        params: DatabaseParams,
        app: AppParams,
        databases: Databases,
        cloud: CloudDatabases,
        start: StartPages,
    ): DatabasesPages =
        DatabasesPages(
            databases,
            cloud,
            start,
            app.places,
            params.scope,
            beforeLeaving = params.leaveProblem,
            openingSplash = params.openingSplash,
        )

    @Provides
    @SingleIn(DatabaseScope::class)
    fun credentialsPages(
        params: DatabaseParams,
        app: AppParams,
        vault: CredentialVault,
        cloud: CloudDatabases,
        backup: () -> CredentialBackup,
    ): CredentialsPages =
        CredentialsPages(
            vault,
            backup().takeIf { app.backsUpCredentials },
            (app.account ?: cloud.binding(params.ledger.location)?.account).takeIf { app.backsUpCredentials },
        )

    @Provides
    @SingleIn(DatabaseScope::class)
    fun deviceRows(
        params: DatabaseParams,
        database: DatabasePages,
        databases: DatabasesPages,
        cloud: CloudDatabases,
        vault: CredentialVault,
    ): DeviceRows = DeviceRows(params.ledger, database, databases, cloud, vault)
}
