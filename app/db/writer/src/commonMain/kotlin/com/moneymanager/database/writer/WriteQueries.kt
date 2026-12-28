package com.moneymanager.database.writer

import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LedgerDriverAccess
import com.moneymanager.database.sql.write.decisions.DecisionsQueries
import com.moneymanager.database.sql.write.decisions.HistoryQueries
import com.moneymanager.database.sql.write.decisions.ReconciliationQueries
import com.moneymanager.database.sql.write.decisions.SuggestionsQueries
import com.moneymanager.database.sql.write.entities.AssetsQueries
import com.moneymanager.database.sql.write.entities.AttributesQueries
import com.moneymanager.database.sql.write.entities.CataloguesQueries
import com.moneymanager.database.sql.write.entities.CategoriesQueries
import com.moneymanager.database.sql.write.entities.EntitiesQueries
import com.moneymanager.database.sql.write.entities.SettingsQueries
import com.moneymanager.database.sql.write.ledger.LedgerQueries
import com.moneymanager.database.sql.write.ledger.MatchingEvidenceQueries
import com.moneymanager.database.sql.write.sources.DownloadsQueries
import com.moneymanager.database.sql.write.sources.FilesQueries
import com.moneymanager.database.sql.write.sources.ImportFoldersQueries
import com.moneymanager.database.sql.write.sources.OrdersQueries
import com.moneymanager.database.sql.write.sources.SourceLifecycleQueries
import com.moneymanager.database.sql.write.sources.StrategiesQueries

/** Every query that writes. Each is made when asked for, which costs one small object. */
class WriteQueries internal constructor(
    private val driver: SqlDriver,
) {
    val decisionsQueries: DecisionsQueries get() = DecisionsQueries(driver)
    val historyQueries: HistoryQueries get() = HistoryQueries(driver)
    val reconciliationQueries: ReconciliationQueries get() = ReconciliationQueries(driver)
    val suggestionsQueries: SuggestionsQueries get() = SuggestionsQueries(driver)
    val assetsQueries: AssetsQueries get() = AssetsQueries(driver)
    val attributesQueries: AttributesQueries get() = AttributesQueries(driver)
    val cataloguesQueries: CataloguesQueries get() = CataloguesQueries(driver)
    val categoriesQueries: CategoriesQueries get() = CategoriesQueries(driver)
    val entitiesQueries: EntitiesQueries get() = EntitiesQueries(driver)
    val settingsQueries: SettingsQueries get() = SettingsQueries(driver)
    val ledgerQueries: LedgerQueries get() = LedgerQueries(driver)
    val matchingEvidenceQueries: MatchingEvidenceQueries get() = MatchingEvidenceQueries(driver)
    val downloadsQueries: DownloadsQueries get() = DownloadsQueries(driver)
    val filesQueries: FilesQueries get() = FilesQueries(driver)
    val importFoldersQueries: ImportFoldersQueries get() = ImportFoldersQueries(driver)
    val ordersQueries: OrdersQueries get() = OrdersQueries(driver)
    val sourceLifecycleQueries: SourceLifecycleQueries get() = SourceLifecycleQueries(driver)
    val strategiesQueries: StrategiesQueries get() = StrategiesQueries(driver)
}

/**
 * The queries that write. Only the import engine can depend on this module, so whatever changes the database is one of its
 * functions.
 */
@OptIn(LedgerDriverAccess::class)
val LedgerDatabase.write: WriteQueries get() = WriteQueries(driver)
