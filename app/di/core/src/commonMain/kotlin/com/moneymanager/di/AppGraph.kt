package com.moneymanager.di

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.scope.AppScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.status.di.OF_THE_APP
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.presenter.wizard.di.StartFrom
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CredentialBackup
import com.moneymanager.session.Databases
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory

/**
 * What there is one of, whichever database is open. The bindings come from the `di` module beside each module that is
 * wired in: Metro merges every one that is on this module's compile classpath, which is why this module depends on each
 * of them though it names none.
 */
@DependencyGraph(AppScope::class)
interface AppGraph : DatabaseGraph.Factory {
    val params: AppParams
    val databases: Databases
    val cloud: CloudDatabases
    val vault: CredentialVault
    val providers: RemoteStorageProviderFactory
    val backup: CredentialBackup
    val memory: DeviceMemory

    @Named(OF_THE_APP)
    val cloudPages: CloudPages
    val startFrom: StartFrom
    val startPages: StartPages

    /** This device, as every change says it. */
    val device: Device

    /** The time and device of a change made now. */
    val stamp: ChangeStamp

    @DependencyGraph.Factory
    interface Factory {
        fun create(
            @Provides params: AppParams,
        ): AppGraph
    }
}

fun createAppGraph(params: AppParams): AppGraph = createGraphFactory<AppGraph.Factory>().create(params)
