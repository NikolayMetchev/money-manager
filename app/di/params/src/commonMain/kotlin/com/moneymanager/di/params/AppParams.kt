package com.moneymanager.di.params

import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.apiimporter.PlatformTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.VaultStorage
import com.moneymanager.database.LedgerStore
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.strategycatalog.Catalogue
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlin.time.Clock

/** What a front end has to say about the device it runs on, for the app's graph. */
class AppParams(
    val settings: LocalSettings,
    val store: LedgerStore,
    val vaultStorage: VaultStorage,
    /** The credentials file that goes with the database at a location. */
    val vaultPath: (database: String) -> String,
    /** The clouds a database can be kept in, signed in to with what the credentials file holds. */
    val cloudProviders: (CredentialVault) -> RemoteStorageProviderFactory,
    /** The account that the app's own client signs in with. Null where it has none. */
    val account: CloudAccount?,
    /** What the device is called, unless a person named it in the app. */
    val deviceName: String,
    /** Outlives the pages of any one database. */
    val scope: CoroutineScope,
    /** Where new databases go. */
    val places: Places,
    /** What opens folders of statements, on the device and on Google Drive. */
    val folderSources: (CredentialVault) -> FolderSources,
    val catalogue: () -> Catalogue = { Catalogue() },
    val http: () -> HttpTransport = { PlatformTransport() },
    /** Signs in with a person's own Google client, where the device can. */
    val ownAccount: ((clientId: String, clientSecret: String) -> CloudAccount)? = null,
    /** Asked before the database is replaced under what is being saved. False leaves it as it is. */
    val beforeReplacing: suspend () -> Boolean = { true },
    /** Whether the credentials file can be backed up to the cloud from the app. */
    val backsUpCredentials: Boolean = true,
    val clock: Clock = Clock.System,
    /** The zone that says which day it is, and on which day something happened. */
    val zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
)
