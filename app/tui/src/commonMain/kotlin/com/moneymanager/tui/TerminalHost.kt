package com.moneymanager.tui

import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.Device
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.session.Databases
import com.moneymanager.strategycatalog.Catalogue

/** An open database and what the terminal needs beside it. */
class OpenDatabase(
    val databases: Databases,
    val cloud: CloudDatabases,
    val vault: CredentialVault,
    val memory: DeviceMemory,
    val device: () -> Device,
    val http: () -> HttpTransport,
    /** Looks through the import folders, on this device and on Google Drive. */
    val scanner: (Ledger, Device) -> FolderScanner,
    /** Opens folders to browse and to find files in. */
    val folders: FolderSources,
    /** Takes the password of the copy in the cloud until one opens it. */
    val unlockCloud: suspend () -> Unit,
    /** The cloud that a database can be shared through or kept in, or null where there is none. */
    val account: CloudAccount?,
    val providers: RemoteStorageProviderFactory,
    val catalogue: () -> Catalogue,
    /** Where new databases go. */
    val places: Places,
    val computersName: String,
)

/**
 * How the terminal opens and closes databases. The command line supplies it, so that `mm tui` follows the same rules as
 * every other command: `--db`, the database opened last, cloud copies and `--push`.
 */
interface TerminalHost {
    /**
     * Opens the database at [location], or the one to start with when null, creating it when a named one isn't there,
     * runs [use] on it and closes it. Questions go to [prompter]. Returns what went wrong with the cloud on closing.
     */
    suspend fun withDatabase(
        location: String?,
        prompter: DialogPrompter,
        use: suspend (OpenDatabase) -> Unit,
    ): String?

    /** A location to offer for a database to open. */
    fun suggested(): String?
}
