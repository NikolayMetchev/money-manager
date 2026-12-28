package com.moneymanager.presenter.status.di

import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.AppScope
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.session.Databases
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The name of the pages of the copy in the cloud that are there whichever database is open, such as to close it. */
const val OF_THE_APP = "app"

/** The pages of the copy in the cloud that a front end asks before it closes. */
@ContributesTo(AppScope::class)
@BindingContainer
object AppCloudPagesModule {
    @Provides
    @SingleIn(AppScope::class)
    @Named(OF_THE_APP)
    fun cloudPages(
        params: AppParams,
        databases: Databases,
        cloud: CloudDatabases,
        memory: DeviceMemory,
    ): CloudPages = CloudPages(databases, cloud, memory, params.scope, params.beforeReplacing)
}

/** The pages of the copy in the cloud of one open database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object CloudPagesModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun cloudPages(
        params: DatabaseParams,
        databases: Databases,
        cloud: CloudDatabases,
        memory: DeviceMemory,
    ): CloudPages = CloudPages(databases, cloud, memory, params.scope, params.beforeReplacing)
}
