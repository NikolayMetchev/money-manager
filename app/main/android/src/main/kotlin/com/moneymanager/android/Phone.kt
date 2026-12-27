package com.moneymanager.android

import android.content.Context
import android.os.Build
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.AndroidLedgerStore
import com.moneymanager.di.params.AppParams
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.importfilesource.localfolder.SafFolderImportFileSource
import com.moneymanager.localsettings.AndroidLocalSettings
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.NamedPlaces
import com.moneymanager.remotestorage.googledrive.AndroidGoogleAccessTokenSource
import com.moneymanager.remotestorage.googledrive.DRIVE_FILE_SCOPE
import com.moneymanager.remotestorage.googledrive.DRIVE_READONLY_SCOPE
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleAuthConsentLauncher
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.session.DEFAULT_DATABASE_NAME
import com.moneymanager.ui.App
import com.moneymanager.ui.Platform
import com.moneymanager.ui.driveProviders
import com.moneymanager.ui.open
import com.moneymanager.ui.rememberDatabaseImport
import com.moneymanager.ui.screens.database.DatabaseOutside
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import java.util.Currency
import java.util.Locale

/**
 * The app on a phone, one for as long as the process lives: an activity that is made again finds the database open and
 * what was running still running.
 */
internal class Phone(
    context: Context,
) {
    /** The consent sheet of Google's sign-in, which the activity shows. */
    val consent = GoogleAuthConsentLauncher()

    /** Files that other apps shared with this one, until they are taken. */
    val shared = Channel<List<SourceFile>>(Channel.UNLIMITED)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store = AndroidLedgerStore(context)
    private val places = NamedPlaces(store)

    val app: App

    init {
        val database = AndroidGoogleAccessTokenSource(context, consent, listOf(DRIVE_FILE_SCOPE))
        // A folder's files were put there by a person, which the access to what the app made doesn't see.
        val folders = AndroidGoogleAccessTokenSource(context, consent, listOf(DRIVE_FILE_SCOPE, DRIVE_READONLY_SCOPE))
        val platform =
            Platform(
                currency = runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull(),
                files = {
                    DatabaseOutside(
                        chooseFile = rememberDatabaseImport(store, places),
                        showsPaths = false,
                    )
                },
            )
        app =
            App(platform) { beforeReplacing ->
                AppParams(
                    AndroidLocalSettings(context),
                    store,
                    FileVaultStorage(),
                    { vaultPathBesideDatabaseFile(store.canonical(it)) },
                    cloudProviders = { driveProviders({ database }) },
                    account = CloudAccount(GOOGLE_DRIVE_PROVIDER_ID),
                    deviceName = Build.MODEL,
                    scope = scope,
                    places = places,
                    folderSources = {
                        FolderSources(
                            local = { folder ->
                                if (SafFolderImportFileSource.isDocumentTreeRef(folder)) {
                                    SafFolderImportFileSource(context.contentResolver, folder)
                                } else {
                                    LocalFolderImportFileSource(folder)
                                }
                            },
                            drive = { folder ->
                                if (!folders.isSignedInWithRequiredScopes()) folders.signIn()
                                DriveImportFileSource(folders, folder)
                            },
                        )
                    },
                    beforeReplacing = beforeReplacing,
                )
            }
        app.bindVault(store.canonical(DEFAULT_DATABASE_NAME))
    }

    /** What the app starts with, once. */
    val start = scope.async { app.open() }
}
