package com.moneymanager.screens.desktop

import com.moneymanager.browser.SystemBrowserLauncher
import com.moneymanager.computername.computersName
import com.moneymanager.core.cloud.CloudAccount
import com.moneymanager.core.db.FileLedgerStore
import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.localsettings.desktopLocalSettings
import com.moneymanager.pages.sources.FolderSources
import com.moneymanager.pages.wizard.AppFolderPlaces
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleDriveCredentials
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.remotestorage.googledrive.loopback.googleDriveTokenSource
import com.moneymanager.remotestorage.googledrive.loopback.loopbackRemoteStorageProviderFactory
import com.moneymanager.screens.database.DatabaseOutside
import com.moneymanager.screens.shell.App
import com.moneymanager.screens.shell.Platform
import kotlinx.coroutines.CoroutineScope
import java.util.Currency
import java.util.Locale

/** The app on a computer, with what it opens for itself. */
internal fun desktopApp(scope: CoroutineScope): App {
    val settings = desktopLocalSettings
    val vault = CredentialVaultImpl(FileVaultStorage(), ::vaultPathBesideDatabaseFile, settings)
    vault.bindToDatabase(defaultDatabaseFile().toString())
    return App(
        desktopPlatform,
        settings,
        FileLedgerStore(),
        vault,
        loopbackRemoteStorageProviderFactory(vault, SystemBrowserLauncher()),
        CloudAccount(GOOGLE_DRIVE_PROVIDER_ID).takeIf { GoogleOAuthDefaults.isConfigured },
        scope,
    )
}

private val desktopPlatform =
    Platform(
        deviceName = computersName(),
        currency = runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull(),
        places = AppFolderPlaces,
        folderSources = { vault ->
            val drive by lazy { googleDriveTokenSource(GoogleOAuthDefaults.providerConfig(), vault, SystemBrowserLauncher()) }
            FolderSources(
                local = { LocalFolderImportFileSource(it) },
                drive = { folder ->
                    if (!drive.isSignedInWithRequiredScopes()) drive.signIn()
                    DriveImportFileSource(drive, folder)
                },
            )
        },
        files = {
            DatabaseOutside(
                chooseFile = { chooseDatabase(save = false) },
                chooseNew = { chooseDatabase(save = true, suggested = it) },
                chooseVault = { chooseDatabase(save = false) },
            )
        },
        ownAccount = { id, secret -> CloudAccount(GOOGLE_DRIVE_PROVIDER_ID, GoogleDriveCredentials(id, secret).toConfig()) },
    )
