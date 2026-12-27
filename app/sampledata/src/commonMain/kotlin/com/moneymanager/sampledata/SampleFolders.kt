package com.moneymanager.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.importengineapi.FolderLink
import com.moneymanager.importengineapi.ImportRequest

/** A folder on the made-up computer that the card and bank statements were found in. */
internal suspend fun SampleContext.addFolder() {
    val reads = database.read.importFoldersQueries
    val writes = database.write.importFoldersQueries
    val device = reads.deviceByInstallation(SAMPLE_DEVICE.installation).awaitAsOne().id
    // In one transaction: the native driver reads on another connection, which knows no last id.
    val folder =
        database.transactionWithResult {
            writes.insertFolder("Statements")
            val made =
                database.read.ledgerQueries
                    .lastId()
                    .awaitAsOne()
            writes.saveLocalFolder(made, device, "/sample/Statements")
            made
        }
    writes.setFolderAccount(folder, "Monzo", account("Monzo"))
    val source = read(MARCUS_FILE, marcusCsv()).batch.source
    apply(
        ImportRequest(
            time = now,
            folderLinks = listOf(FolderLink(folder, "marcus", "Savings/$MARCUS_FILE", "1", source, null, null)),
        ),
    )
}
