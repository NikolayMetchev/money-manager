package com.moneymanager.ui

import androidx.compose.runtime.Composable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.ui.screens.database.DatabaseOutside

/**
 * What the app needs from the device it runs on, and from the front end that it was started as. A device that lacks
 * something leaves it out, and so what needs it isn't offered.
 */
class Platform(
    /** What the device is called, unless a person named it in the app. */
    val deviceName: String,
    /** The currency of the device's country, such as `GBP`, if it says. */
    val currency: String?,
    /** Where new databases go. */
    val places: Places,
    /** What opens folders of statements, on the device and on Google Drive. */
    val folderSources: (CredentialVault) -> FolderSources,
    /** The device's file dialogs. */
    val files: @Composable () -> DatabaseOutside,
    /** Whether the device has folders that can be looked through. */
    val diskFolders: Boolean = true,
    /** Whether the wizard asks for connections. Not where most providers refuse to be asked. */
    val wizardConnections: Boolean = true,
    /** Signs in with a person's own Google client, where the device can. */
    val ownAccount: ((clientId: String, clientSecret: String) -> CloudAccount)? = null,
)
