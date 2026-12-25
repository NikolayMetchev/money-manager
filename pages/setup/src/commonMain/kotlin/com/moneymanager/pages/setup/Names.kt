package com.moneymanager.pages.setup

import com.moneymanager.core.db.Ledger
import com.moneymanager.core.engine.NamesExport
import com.moneymanager.core.engine.exportNames
import com.moneymanager.core.imports.Change
import com.moneymanager.core.imports.changeOnCopy
import com.moneymanager.core.model.Device
import com.moneymanager.core.strategy.CatalogueInstaller
import com.moneymanager.coroutines.ioDispatcher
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
