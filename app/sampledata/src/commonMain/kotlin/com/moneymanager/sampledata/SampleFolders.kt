package com.moneymanager.sampledata

import com.moneymanager.importengineapi.FolderLink
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.addLocalFolder
import com.moneymanager.importer.setFolderAccount

/** A folder on the made-up computer that the card and bank statements were found in. */
internal suspend fun SampleContext.addFolder() {
    val folder = database.addLocalFolder("Statements", "/sample/Statements", SAMPLE_DEVICE)
    database.setFolderAccount(folder, "Monzo", account("Monzo"))
    val source = read(MARCUS_FILE, marcusCsv()).batch.source
    apply(
        ImportRequest(
            time = now,
            folderLinks = listOf(FolderLink(folder, "marcus", "Savings/$MARCUS_FILE", "1", source, null, null)),
        ),
    )
}
