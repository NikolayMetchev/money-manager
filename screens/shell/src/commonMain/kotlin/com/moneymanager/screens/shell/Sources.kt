package com.moneymanager.screens.shell

import com.moneymanager.core.db.Ledger
import com.moneymanager.core.model.Device
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.core.strategy.PlatformTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.pages.sources.FolderSources
import com.moneymanager.pages.sources.Outside
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePages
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
