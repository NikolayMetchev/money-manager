package com.moneymanager.screens.desktop

import com.moneymanager.browser.SystemBrowserLauncher
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.model.Device
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.core.strategy.PlatformTransport
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.localsettings.desktopLocalSettings
import com.moneymanager.pages.sources.Outside
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.remotestorage.googledrive.loopback.googleDriveTokenSource
import com.moneymanager.screens.sources.SourceScreens
import com.moneymanager.tasks.TaskManager

/** The Sources place, with what it needs from outside the database: the credentials file, the web and the folders. */
internal suspend fun sourceScreens(
    ledger: Ledger,
    device: () -> Device,
    tasks: TaskManager,
): SourceScreens {
    val vault = CredentialVaultImpl(FileVaultStorage(), ::vaultPathBesideDatabaseFile, desktopLocalSettings)
    vault.bindToDatabase(ledger.location)
    val drive by lazy { googleDriveTokenSource(GoogleOAuthDefaults.providerConfig(), vault, SystemBrowserLauncher()) }
    val http by lazy { PlatformTransport() }
    val outside =
        Outside(vault, { http }) { thisDevice ->
            FolderScanner(
                ledger.database,
                { LocalFolderImportFileSource(it) },
                { folder ->
                    if (!drive.isSignedInWithRequiredScopes()) drive.signIn()
                    DriveImportFileSource(drive, folder)
                },
                thisDevice,
            )
        }
    return SourceScreens(SourcePages(ledger.database, device), Runs(ledger, device, tasks, outside), vault)
}
