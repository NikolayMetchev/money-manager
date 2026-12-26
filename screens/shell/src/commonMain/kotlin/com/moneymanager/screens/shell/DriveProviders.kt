package com.moneymanager.screens.shell

import com.moneymanager.remotestorage.RemoteStorageProvider
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.RemoteStorageType
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleAccessTokenSource
import com.moneymanager.remotestorage.googledrive.googleDriveProvider

/**
 * Google Drive on a phone or in a browser, where the system signs in and keeps nothing: one [tokens] serves every
 * connection, and a binding's own client isn't used. Without it [offered], Drive isn't in the list.
 */
fun driveProviders(
    tokens: () -> GoogleAccessTokenSource,
    offered: Boolean = true,
): RemoteStorageProviderFactory =
    object : RemoteStorageProviderFactory {
        override fun types(): List<RemoteStorageType> =
            if (offered) listOf(RemoteStorageType(GOOGLE_DRIVE_PROVIDER_ID, "Google Drive")) else emptyList()

        override fun create(
            providerId: String,
            config: String?,
            subfolder: String?,
        ): RemoteStorageProvider {
            require(providerId == GOOGLE_DRIVE_PROVIDER_ID) { "Unknown remote storage provider: $providerId" }
            check(offered) { "Google Drive isn't set up in this build" }
            return googleDriveProvider(tokens(), subfolder)
        }
    }
