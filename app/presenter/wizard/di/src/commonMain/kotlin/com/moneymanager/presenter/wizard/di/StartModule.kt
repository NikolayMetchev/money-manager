package com.moneymanager.presenter.wizard.di

import com.moneymanager.di.params.AppParams
import com.moneymanager.di.scope.AppScope
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.session.Databases
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The screen where a database is chosen. */
@ContributesTo(AppScope::class)
@BindingContainer
object StartModule {
    @Provides
    @SingleIn(AppScope::class)
    fun startFrom(
        app: AppParams,
        databases: Databases,
        cloud: CloudDatabases,
    ): StartFrom = StartFrom { gone -> StartPages(databases, cloud, app.places, app.account, gone) }

    @Provides
    fun startPages(from: StartFrom): StartPages = from.pages(gone = null)
}
