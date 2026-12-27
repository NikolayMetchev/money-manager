package com.moneymanager.presenter.core.di

import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.Memory
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** What this device remembers of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object DatabaseMemoryModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun memory(
        params: DatabaseParams,
        memory: DeviceMemory,
    ): Memory = memory.database(params.ledger.location)
}
