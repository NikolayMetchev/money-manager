package com.moneymanager.screens.cli

import com.moneymanager.browser.BrowserLauncher
import com.moneymanager.browser.PrintUrlBrowserLauncher
import com.moneymanager.browser.SystemBrowserLauncher
import com.moneymanager.computername.computersName
import com.moneymanager.core.db.LedgerStore
import com.moneymanager.core.model.Device
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.core.strategy.PlatformTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.VaultStorage
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.importfilesource.source.ImportFileSource
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.frame.deviceName
import com.moneymanager.pages.frame.installation
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.remotestorage.googledrive.loopback.googleDriveTokenSource
import com.moneymanager.remotestorage.googledrive.loopback.loopbackRemoteStorageProviderFactory
import com.moneymanager.terminal.Interrupts
import com.moneymanager.terminal.stderrIsTerminal
import kotlinx.io.files.Path

/** What differs between a real run and a test. */
internal class CliPlatform(
    val store: LedgerStore,
    /** Read only when a command needs them: `version` and `pdf-lines` touch nothing on the device. */
    val settings: () -> LocalSettings,
    val logFile: () -> Path?,
    val version: String = GeneratedVersion.VERSION,
    val vaultStorage: VaultStorage = FileVaultStorage(),
    /** The clouds a database can be kept in, signed in to with what the credentials file holds. */
    val cloud: (CredentialVault, BrowserLauncher) -> RemoteStorageProviderFactory = ::loopbackRemoteStorageProviderFactory,
    val driveFolder: (CredentialVault, BrowserLauncher) -> suspend (String) -> ImportFileSource = ::openDriveFolder,
    val localFolder: suspend (String) -> ImportFileSource = { LocalFolderImportFileSource(it) },
    val http: () -> HttpTransport = { PlatformTransport() },
    val interrupts: Interrupts = Interrupts.System,
    val stderrIsTerminal: () -> Boolean = ::stderrIsTerminal,
    private val systemBrowser: () -> BrowserLauncher = ::SystemBrowserLauncher,
) {
    /** This device, as the desktop app says it too: every change says which one made it. */
    fun device(): Device = DeviceMemory(settings()).let { Device(it.installation(), it.deviceName(computersName())) }

    /**
     * Where a sign-in page is shown. Without a person nothing is opened, as `mm` would wait for ever; `--no-browser`
     * prints the address, for a machine reached over SSH.
     */
    fun browser(
        noBrowser: Boolean,
        interactive: Boolean,
        print: (String) -> Unit,
    ): BrowserLauncher =
        when {
            noBrowser -> PrintUrlBrowserLauncher(print)
            interactive -> systemBrowser()
            else -> BrowserLauncher { error("Signing in to Google needs a person: run mm in a terminal") }
        }

    companion object {
        fun system(): CliPlatform = CliPlatform(fileLedgerStore(), ::systemLocalSettings, ::defaultLogFile)
    }
}

private fun openDriveFolder(
    vault: CredentialVault,
    browser: BrowserLauncher,
): suspend (String) -> ImportFileSource {
    val token by lazy { googleDriveTokenSource(GoogleOAuthDefaults.providerConfig(), vault, browser) }
    return { folder ->
        if (!token.isSignedInWithRequiredScopes()) token.signIn()
        DriveImportFileSource(token, folder)
    }
}

internal expect fun fileLedgerStore(): LedgerStore

/** The settings file that the desktop app uses too, so that `mm` opens what was opened last. */
internal expect fun systemLocalSettings(): LocalSettings
