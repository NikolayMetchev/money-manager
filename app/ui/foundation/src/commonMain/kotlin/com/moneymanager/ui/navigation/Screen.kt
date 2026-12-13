package com.moneymanager.ui.navigation

import androidx.navigation3.runtime.NavKey
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.AssetIdSerializer
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.ExchangeOrderId
import com.moneymanager.domain.model.ImportDirectoryId
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.strategy.StrategyKind
import kotlinx.serialization.Serializable

@Serializable
enum class ImportTab { FILES, API, MISC, TIMELINE, RECONCILIATION, PAYSLIPS, P60 }

/** The sub-tabs of the Reconciliation import tab; part of the destination so Back returns to the one that was showing. */
@Serializable
enum class ReconciliationSubTab { EXTERNAL, MANUAL, CARDS, BALANCES }

/**
 * Navigation destinations. Serializable [NavKey]s so the back stack survives process death via
 * `rememberNavBackStack` (titles are computed properties, not serialized state).
 */
@Serializable
sealed class Screen : NavKey {
    abstract val title: String

    @Serializable
    data class Accounts(
        val scrollToAccountId: AccountId? = null,
    ) : Screen() {
        override val title: String get() = "Accounts"
    }

    @Serializable
    data object Currencies : Screen() {
        override val title: String get() = "Currencies"
    }

    @Serializable
    data object Categories : Screen() {
        override val title: String get() = "Categories"
    }

    @Serializable
    data object People : Screen() {
        override val title: String get() = "People"
    }

    @Serializable
    data class PeopleScroll(
        val personId: PersonId,
    ) : Screen() {
        override val title: String get() = "People"
    }

    @Serializable
    data class Imports(
        val tab: ImportTab = ImportTab.FILES,
        val reconciliationSubTab: ReconciliationSubTab = ReconciliationSubTab.EXTERNAL,
    ) : Screen() {
        override val title: String get() = "Imports"
    }

    @Serializable
    data object CsvStrategies : Screen() {
        override val title: String get() = "Import Strategies"
    }

    @Serializable
    data class CsvStrategyEditor(
        val strategyId: CsvImportStrategyId? = null,
        // The file the editor starts with as its sample: the one a strategy is being created from. Editing needs none.
        val sampleImportId: CsvImportId? = null,
    ) : Screen() {
        override val title: String get() = if (strategyId == null) "Create Strategy" else "Edit Strategy"
    }

    @Serializable
    data object ApiStrategies : Screen() {
        override val title: String get() = "API Import Strategies"
    }

    @Serializable
    data class StrategyCatalog(
        val kindFilter: StrategyKind? = null,
    ) : Screen() {
        override val title: String get() = "Strategy Catalog"
    }

    @Serializable
    data class ApiStrategyEditor(
        val strategyId: ApiImportStrategyId? = null,
    ) : Screen() {
        override val title: String get() = if (strategyId == null) "Create API Strategy" else "Edit API Strategy"
    }

    @Serializable
    data object Settings : Screen() {
        override val title: String get() = "Settings"
    }

    @Serializable
    data object DatabaseSizeBreakdown : Screen() {
        override val title: String get() = "Database Size Breakdown"
    }

    @Serializable
    data class AccountTransactions(
        val accountId: AccountId,
        val accountName: String,
        val scrollToTransferId: TransferId? = null,
        @Serializable(with = AssetIdSerializer::class)
        val selectedAssetId: AssetId? = null,
    ) : Screen() {
        override val title: String get() = accountName
    }

    @Serializable
    data class CsvImportDetail(
        val importId: CsvImportId,
        val scrollToRowIndex: Long? = null,
        /** Column name to the cell values the file's table opens filtered to. */
        val columnFilter: Map<String, Set<String>> = emptyMap(),
    ) : Screen() {
        override val title: String get() = "CSV Import"
    }

    @Serializable
    data class AuditHistory(
        val transferId: TransferId,
    ) : Screen() {
        override val title: String get() = "Audit History"
    }

    @Serializable
    data class AccountAuditHistory(
        val accountId: AccountId,
        val accountName: String,
    ) : Screen() {
        override val title: String get() = "Account Audit: $accountName"
    }

    @Serializable
    data class PersonAuditHistory(
        val personId: PersonId,
        val personName: String,
    ) : Screen() {
        override val title: String get() = "Person Audit: $personName"
    }

    @Serializable
    data class CurrencyAuditHistory(
        val currencyId: CurrencyId,
        val currencyCode: String,
    ) : Screen() {
        override val title: String get() = "Currency Audit: $currencyCode"
    }

    @Serializable
    data class CategoryAuditHistory(
        val categoryId: Long,
        val categoryName: String,
    ) : Screen() {
        override val title: String get() = "Category Audit: $categoryName"
    }

    @Serializable
    data class ApiStrategyAuditHistory(
        val strategyId: ApiImportStrategyId,
        val strategyName: String,
    ) : Screen() {
        override val title: String get() = "API Strategy Audit: $strategyName"
    }

    @Serializable
    data class CsvStrategyAuditHistory(
        val strategyId: CsvImportStrategyId,
        val strategyName: String,
    ) : Screen() {
        override val title: String get() = "CSV Strategy Audit: $strategyName"
    }

    @Serializable
    data class ImportDirectoryAuditHistory(
        val directoryId: ImportDirectoryId,
        val directoryName: String,
    ) : Screen() {
        override val title: String get() = "Import Directory Audit: $directoryName"
    }

    @Serializable
    data object ConnectApi : Screen() {
        override val title: String get() = "Connect API Account"
    }

    @Serializable
    data class ExchangeOrders(
        val accountId: AccountId,
        val accountName: String,
    ) : Screen() {
        override val title: String get() = "$accountName Orders"
    }

    @Serializable
    data class ExchangeOrderDetail(
        val orderId: ExchangeOrderId,
    ) : Screen() {
        override val title: String get() = "Order"
    }

    @Serializable
    data class ExchangeOrderAuditHistory(
        val orderId: ExchangeOrderId,
    ) : Screen() {
        override val title: String get() = "Order Audit"
    }

    @Serializable
    data class ApiSessionTraffic(
        val sessionId: ApiSessionId,
        /** When non-null the traffic screen should scroll to this request/response pair. */
        val highlightRequestId: ApiRequestId? = null,
        /** When non-null the traffic screen should expand and highlight this JSONPath. */
        val highlightJsonPath: String? = null,
    ) : Screen() {
        override val title: String get() = "API Traffic"
    }
}
