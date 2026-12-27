package com.moneymanager.database

import app.cash.sqldelight.db.SqlDriver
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
import com.moneymanager.database.sql.write.ledger.IntegrityChecksQueries
import com.moneymanager.database.sql.write.ledger.LedgerQueries
import com.moneymanager.database.sql.write.ledger.MatchingEvidenceQueries
import com.moneymanager.database.sql.write.sources.DownloadsQueries
import com.moneymanager.database.sql.write.sources.FilesQueries
import com.moneymanager.database.sql.write.sources.ImportFoldersQueries
import com.moneymanager.database.sql.write.sources.OrdersQueries
import com.moneymanager.database.sql.write.sources.SourceLifecycleQueries
import com.moneymanager.database.sql.write.sources.StrategiesQueries
import com.moneymanager.database.sql.write.decisions.MoneyManagerDatabase as DecisionWriteDatabase
import com.moneymanager.database.sql.write.entities.MoneyManagerDatabase as EntityWriteDatabase
import com.moneymanager.database.sql.write.ledger.MoneyManagerDatabase as LedgerWriteDatabase
import com.moneymanager.database.sql.write.sources.MoneyManagerDatabase as SourceWriteDatabase

/** Every query that writes. */
class WriteQueries internal constructor(
    driver: SqlDriver,
) {
    private val decisions = DecisionWriteDatabase(driver)
    private val entities = EntityWriteDatabase(driver)
    private val ledger = LedgerWriteDatabase(driver)
    private val sources = SourceWriteDatabase(driver)

    val decisionsQueries: DecisionsQueries get() = decisions.decisionsQueries
    val historyQueries: HistoryQueries get() = decisions.historyQueries
    val reconciliationQueries: ReconciliationQueries get() = decisions.reconciliationQueries
    val suggestionsQueries: SuggestionsQueries get() = decisions.suggestionsQueries
    val assetsQueries: AssetsQueries get() = entities.assetsQueries
    val attributesQueries: AttributesQueries get() = entities.attributesQueries
    val cataloguesQueries: CataloguesQueries get() = entities.cataloguesQueries
    val categoriesQueries: CategoriesQueries get() = entities.categoriesQueries
    val entitiesQueries: EntitiesQueries get() = entities.entitiesQueries
    val settingsQueries: SettingsQueries get() = entities.settingsQueries
    val integrityChecksQueries: IntegrityChecksQueries get() = ledger.integrityChecksQueries
    val ledgerQueries: LedgerQueries get() = ledger.ledgerQueries
    val matchingEvidenceQueries: MatchingEvidenceQueries get() = ledger.matchingEvidenceQueries
    val downloadsQueries: DownloadsQueries get() = sources.downloadsQueries
    val filesQueries: FilesQueries get() = sources.filesQueries
    val importFoldersQueries: ImportFoldersQueries get() = sources.importFoldersQueries
    val ordersQueries: OrdersQueries get() = sources.ordersQueries
    val sourceLifecycleQueries: SourceLifecycleQueries get() = sources.sourceLifecycleQueries
    val strategiesQueries: StrategiesQueries get() = sources.strategiesQueries
}
