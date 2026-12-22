package com.moneymanager.core.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.engine.FolderLink
import com.moneymanager.core.engine.ImportRequest

internal const val SAMPLE_INSTALLATION = "00000000-0000-0000-0000-000000000000"

/** A folder on a made-up computer that the card and bank statements were found in. */
internal suspend fun SampleContext.addFolder() {
    val queries = database.importFoldersQueries
    queries.registerDevice(SAMPLE_INSTALLATION, "Sample computer")
    val device = queries.deviceByInstallation(SAMPLE_INSTALLATION).awaitAsOne().id
    queries.insertFolder("Statements")
    val folder = database.ledgerQueries.lastId().awaitAsOne()
    queries.saveLocalFolder(folder, device, "/sample/Statements")
    queries.setFolderAccount(folder, "Monzo", account("Monzo"))
    val source = read(MARCUS_FILE, marcusCsv(), null).batch.source
    apply(
        ImportRequest(
            time = now,
            folderLinks = listOf(FolderLink(folder, "marcus", "Savings/$MARCUS_FILE", "1", source, null, null)),
            device = device,
        ),
    )
}
