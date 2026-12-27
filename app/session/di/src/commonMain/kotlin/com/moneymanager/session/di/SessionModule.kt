package com.moneymanager.session.di

import com.moneymanager.di.params.AppParams
import com.moneymanager.di.scope.AppScope
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.session.Databases
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** Which database is open. */
@ContributesTo(AppScope::class)
@BindingContainer
object SessionModule {
    @Provides
    @SingleIn(AppScope::class)
    fun databases(
        params: AppParams,
        cloud: CloudDatabases,
    ): Databases = Databases(params.store, params.settings, cloud)
}
