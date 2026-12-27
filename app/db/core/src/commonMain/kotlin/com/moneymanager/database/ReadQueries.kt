package com.moneymanager.database

import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.database.sql.read.decisions.DecisionsQueries
import com.moneymanager.database.sql.read.decisions.HistoryQueries
import com.moneymanager.database.sql.read.decisions.ReconciliationQueries
import com.moneymanager.database.sql.read.decisions.SourceMarkQueries
import com.moneymanager.database.sql.read.decisions.SuggestionsQueries
import com.moneymanager.database.sql.read.entities.AssetsQueries
import com.moneymanager.database.sql.read.entities.AttributesQueries
import com.moneymanager.database.sql.read.entities.CataloguesQueries
import com.moneymanager.database.sql.read.entities.CategoriesQueries
import com.moneymanager.database.sql.read.entities.EntitiesQueries
import com.moneymanager.database.sql.read.entities.SettingsQueries
import com.moneymanager.database.sql.read.ledger.AccountPagesQueries
import com.moneymanager.database.sql.read.ledger.IntegrityChecksQueries
import com.moneymanager.database.sql.read.ledger.LedgerQueries
import com.moneymanager.database.sql.read.ledger.MatchingEvidenceQueries
import com.moneymanager.database.sql.read.ledger.PayPagesQueries
import com.moneymanager.database.sql.read.ledger.QueriesQueries
import com.moneymanager.database.sql.read.ledger.ReportQueries
import com.moneymanager.database.sql.read.ledger.TransactionsQueries
import com.moneymanager.database.sql.read.sources.DownloadsQueries
import com.moneymanager.database.sql.read.sources.FilesQueries
import com.moneymanager.database.sql.read.sources.ImportFoldersQueries
import com.moneymanager.database.sql.read.sources.OrdersQueries
import com.moneymanager.database.sql.read.sources.SourceLifecycleQueries
import com.moneymanager.database.sql.read.sources.StrategiesQueries
import com.moneymanager.database.sql.read.decisions.MoneyManagerDatabase as DecisionReadDatabase
import com.moneymanager.database.sql.read.entities.MoneyManagerDatabase as EntityReadDatabase
import com.moneymanager.database.sql.read.ledger.MoneyManagerDatabase as LedgerReadDatabase
import com.moneymanager.database.sql.read.sources.MoneyManagerDatabase as SourceReadDatabase

/** Every query that reads. */
class ReadQueries internal constructor(
    driver: SqlDriver,
) {
    private val decisions = DecisionReadDatabase(driver)
    private val entities = EntityReadDatabase(driver)
    private val ledger = LedgerReadDatabase(driver)
    private val sources = SourceReadDatabase(driver)

    val decisionsQueries: DecisionsQueries get() = decisions.decisionsQueries
    val historyQueries: HistoryQueries get() = decisions.historyQueries
    val reconciliationQueries: ReconciliationQueries get() = decisions.reconciliationQueries
    val sourceMarkQueries: SourceMarkQueries get() = decisions.sourceMarkQueries
    val suggestionsQueries: SuggestionsQueries get() = decisions.suggestionsQueries
    val assetsQueries: AssetsQueries get() = entities.assetsQueries
    val attributesQueries: AttributesQueries get() = entities.attributesQueries
    val cataloguesQueries: CataloguesQueries get() = entities.cataloguesQueries
    val categoriesQueries: CategoriesQueries get() = entities.categoriesQueries
    val entitiesQueries: EntitiesQueries get() = entities.entitiesQueries
    val settingsQueries: SettingsQueries get() = entities.settingsQueries
    val accountPagesQueries: AccountPagesQueries get() = ledger.accountPagesQueries
    val integrityChecksQueries: IntegrityChecksQueries get() = ledger.integrityChecksQueries
    val ledgerQueries: LedgerQueries get() = ledger.ledgerQueries
    val matchingEvidenceQueries: MatchingEvidenceQueries get() = ledger.matchingEvidenceQueries
    val payPagesQueries: PayPagesQueries get() = ledger.payPagesQueries
    val queriesQueries: QueriesQueries get() = ledger.queriesQueries
    val reportQueries: ReportQueries get() = ledger.reportQueries
    val transactionsQueries: TransactionsQueries get() = ledger.transactionsQueries
    val downloadsQueries: DownloadsQueries get() = sources.downloadsQueries
    val filesQueries: FilesQueries get() = sources.filesQueries
    val importFoldersQueries: ImportFoldersQueries get() = sources.importFoldersQueries
    val ordersQueries: OrdersQueries get() = sources.ordersQueries
    val sourceLifecycleQueries: SourceLifecycleQueries get() = sources.sourceLifecycleQueries
    val strategiesQueries: StrategiesQueries get() = sources.strategiesQueries
}
