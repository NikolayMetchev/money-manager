package com.moneymanager.screens.web

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.moneymanager.core.cloud.CloudAccount
import com.moneymanager.core.db.WebLedgerStore
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.DEFAULT_VAULT_FILE_NAME
import com.moneymanager.credentialvault.LocalStorageVaultStorage
import com.moneymanager.localsettings.JsonLocalSettings
import com.moneymanager.localsettings.LocalStorageText
import com.moneymanager.pages.sources.FolderSources
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.wizard.NamedPlaces
import com.moneymanager.pages.wizard.StartPages
import com.moneymanager.remotestorage.googledrive.BrowserGoogleAccessTokenSource
import com.moneymanager.remotestorage.googledrive.DRIVE_FILE_SCOPE
import com.moneymanager.remotestorage.googledrive.DRIVE_READONLY_SCOPE
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.remotestorage.googledrive.webClientId
import com.moneymanager.screens.database.DatabaseOutside
import com.moneymanager.screens.parts.Loading
import com.moneymanager.screens.parts.LocalDownloadNotice
import com.moneymanager.screens.parts.LocalFingers
import com.moneymanager.screens.parts.LocalSystemBack
import com.moneymanager.screens.shell.App
import com.moneymanager.screens.shell.AppContent
import com.moneymanager.screens.shell.Plain
import com.moneymanager.screens.shell.Platform
import com.moneymanager.screens.shell.driveProviders
import com.moneymanager.screens.shell.open
import com.moneymanager.screens.shell.rememberDatabaseImport
import com.moneymanager.sqlite3.driver.WorkerSqliteChannel
import kotlinx.browser.document
import kotlinx.coroutines.MainScope

/** Where :dist puts the database worker, relative to the page. */
private const val WORKER_URL = "node_modules/@moneymanager/sqlite-worker/worker.mjs"

private const val VAULT_PATH = "/$DEFAULT_VAULT_FILE_NAME"

private const val DOWNLOAD_NOTICE =
    "Most banks refuse to be asked by a web page, so a download here usually fails. Download with the app on a computer " +
        "or a phone, and keep the database on Google Drive to see it here."

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val app = browserApp()
    val fingers = touchedByFingers()
    ComposeViewport(checkNotNull(document.body)) {
        CompositionLocalProvider(
            LocalSystemBack provides { enabled, back -> BrowserBack(enabled, back) },
            LocalDownloadNotice provides DOWNLOAD_NOTICE,
            LocalFingers provides fingers,
        ) {
            val start by produceState<StartPages?>(null) { value = app.open() }
            val started = start
            if (started == null) {
                Plain(app) { Loading(what = "Opening") }
            } else {
                AppContent(app, started) { session, show ->
                    WarnOnLeaving(app, session)
                    fileDrops { files ->
                        session.add(files)
                        show(ReportRef)
                    }
                }
            }
        }
    }
}

private fun browserApp(): App {
    val settings = JsonLocalSettings(LocalStorageText())
    val store = WebLedgerStore(WorkerSqliteChannel(WORKER_URL))
    // The browser's databases all sit in one place, so like databases that share a folder they share one file of
    // credentials.
    val vault = CredentialVaultImpl(LocalStorageVaultStorage(), { VAULT_PATH }, settings)
    vault.bindToDatabase("")
    val webClient = GoogleOAuthDefaults.webClientId
    val drive by lazy { BrowserGoogleAccessTokenSource(webClient) }
    val folders by lazy { BrowserGoogleAccessTokenSource(webClient, listOf(DRIVE_FILE_SCOPE, DRIVE_READONLY_SCOPE)) }
    val places = NamedPlaces(store)
    val platform =
        Platform(
            deviceName = "A web browser",
            currency = null,
            places = places,
            folderSources = {
                FolderSources(
                    local = { error("A web page can't look through folders") },
                    drive =
                        webClient.takeIf { it.isNotEmpty() }?.let {
                            { folder: String ->
                                if (!folders.isSignedInWithRequiredScopes()) folders.signIn()
                                DriveImportFileSource(folders, folder)
                            }
                        },
                )
            },
            files = { DatabaseOutside(chooseFile = rememberDatabaseImport(store, places), showsPaths = false) },
            diskFolders = false,
            wizardConnections = false,
        )
    return App(
        platform,
        settings,
        store,
        vault,
        driveProviders({ drive }, offered = webClient.isNotEmpty()),
        CloudAccount(GOOGLE_DRIVE_PROVIDER_ID).takeIf { webClient.isNotEmpty() },
        MainScope(),
    )
}
