package com.moneymanager.presenter.wizard.di

import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.wizard.WizardPages
import com.moneymanager.remotestorage.sync.CloudDatabases
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The wizard pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object WizardModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun wizardPages(
        params: DatabaseParams,
        app: AppParams,
        cloud: CloudDatabases,
        memory: DeviceMemory,
        setup: SetupPages,
    ): WizardPages = WizardPages(params.ledger, cloud, app.account, memory, setup.places)
}
