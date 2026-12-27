package com.moneymanager.presenter.setup

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.Device
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.changeOnCopy
import com.moneymanager.importer.NamesExport
import com.moneymanager.importer.exportNames
import com.moneymanager.strategycatalog.CatalogueInstaller
import kotlinx.coroutines.withContext

/** The names file's name, which says what it holds. */
const val NAMES_FILE = "names.json"

/** Taking the names of accounts, people and assets to another database, and adding them from one. */
class NamesPages(
    private val ledger: Ledger,
    private val device: () -> Device,
) {
    suspend fun export(): NamesExport = withContext(ioDispatcher) { ledger.database.exportNames("Names") }

    /** What adding the names file [text] would do, to confirm after its report. */
    suspend fun add(text: String): Change = ledger.changeOnCopy { CatalogueInstaller(it, device()).previewEntities(text) }
}
