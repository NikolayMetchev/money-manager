package com.moneymanager

import com.moneymanager.browser.SystemBrowserLauncher
import com.moneymanager.computername.computersName
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.database.FileLedgerStore
import com.moneymanager.di.params.AppParams
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.localsettings.desktopLocalSettings
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.AppFolderPlaces
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleDriveCredentials
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.remotestorage.googledrive.loopback.googleDriveTokenSource
import com.moneymanager.remotestorage.googledrive.loopback.loopbackRemoteStorageProviderFactory
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.session.defaultDatabaseFile
import com.moneymanager.ui.App
import com.moneymanager.ui.Platform
import com.moneymanager.ui.screens.database.DatabaseOutside
import kotlinx.coroutines.CoroutineScope
import java.util.Currency
import java.util.Locale

/** The app on a computer, with what it opens for itself. */
internal fun desktopApp(
    scope: CoroutineScope,
    switching: DatabaseSwitchSplash,
): App {
    lateinit var app: App
    app =
        App(desktopPlatform { switching.show { app.databases.current.value } }) { beforeReplacing ->
            AppParams(
                desktopLocalSettings,
                FileLedgerStore(),
                FileVaultStorage(),
                ::vaultPathBesideDatabaseFile,
                cloudProviders = { loopbackRemoteStorageProviderFactory(it, SystemBrowserLauncher()) },
                account = CloudAccount(GOOGLE_DRIVE_PROVIDER_ID).takeIf { GoogleOAuthDefaults.isConfigured },
                deviceName = computersName(),
                scope = scope,
                places = AppFolderPlaces,
                folderSources = ::desktopFolders,
                ownAccount = { id, secret -> CloudAccount(GOOGLE_DRIVE_PROVIDER_ID, GoogleDriveCredentials(id, secret).toConfig()) },
                beforeReplacing = beforeReplacing,
            )
        }
    app.bindVault(defaultDatabaseFile().toString())
    return app
}

private fun desktopFolders(vault: CredentialVault): FolderSources {
    val drive by lazy { googleDriveTokenSource(GoogleOAuthDefaults.providerConfig(), vault, SystemBrowserLauncher()) }
    return FolderSources(
        local = { LocalFolderImportFileSource(it) },
        drive = { folder ->
            if (!drive.isSignedInWithRequiredScopes()) drive.signIn()
            DriveImportFileSource(drive, folder)
        },
    )
}

private fun desktopPlatform(openingSplash: () -> AutoCloseable?) =
    Platform(
        currency = runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull(),
        openingSplash = openingSplash,
        files = {
            DatabaseOutside(
                chooseFile = { chooseDatabase(save = false) },
                chooseNew = { chooseDatabase(save = true, suggested = it) },
                chooseVault = { chooseDatabase(save = false, title = "Credentials file") },
            )
        },
    )
