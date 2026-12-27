package com.moneymanager.ui

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.PlatformTransport
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.Device
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.imports.Outside
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.tasks.TaskManager

/** What adds to the database, for the places that offer it. */
internal class Sources(
    val pages: SourcePages,
    val runs: Runs,
)

/** The sources of [ledger], with what they need from outside the database: the credentials file, the web and [folders]. */
internal fun sources(
    ledger: Ledger,
    vault: CredentialVault,
    device: () -> Device,
    tasks: TaskManager,
    folders: FolderSources,
): Sources {
    val http by lazy { PlatformTransport() }
    val outside =
        Outside(vault, { http }) { thisDevice ->
            FolderScanner(ledger.database, folders.local, checkNotNull(folders.drive), thisDevice)
        }
    return Sources(SourcePages(ledger.database, folders, device), Runs(ledger, device, tasks, outside))
}
