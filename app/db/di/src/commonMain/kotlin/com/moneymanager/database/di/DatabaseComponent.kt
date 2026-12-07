package com.moneymanager.database.di

import com.moneymanager.database.DatabaseMaintenanceService
import com.moneymanager.database.repository.DeviceReadRepositoryImpl
import com.moneymanager.database.repository.write.DeviceWriteRepositoryImpl
import com.moneymanager.database.service.AccountMappingExportService
import com.moneymanager.database.service.AssetExportService
import com.moneymanager.database.service.CsvStrategyExportService
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.getDeviceInfo
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.repository.AuditReadRepository
import com.moneymanager.domain.repository.ImportTimelineReadRepository
import com.moneymanager.domain.repository.write.AccountAttributeWriteRepository
import com.moneymanager.domain.repository.write.AccountMappingWriteRepository
import com.moneymanager.domain.repository.write.AccountWriteRepository
import com.moneymanager.domain.repository.write.ApiImportStrategyWriteRepository
import com.moneymanager.domain.repository.write.ApiSessionWriteRepository
import com.moneymanager.domain.repository.write.AttributeTypeWriteRepository
import com.moneymanager.domain.repository.write.CategoryWriteRepository
import com.moneymanager.domain.repository.write.CryptoWriteRepository
import com.moneymanager.domain.repository.write.CsvImportStrategyWriteRepository
import com.moneymanager.domain.repository.write.CsvImportWriteRepository
import com.moneymanager.domain.repository.write.CurrencyWriteRepository
import com.moneymanager.domain.repository.write.DeviceWriteRepository
import com.moneymanager.domain.repository.write.ExchangeOrderWriteRepository
import com.moneymanager.domain.repository.write.HolidayCalendarWriteRepository
import com.moneymanager.domain.repository.write.ImportDirectoryWriteRepository
import com.moneymanager.domain.repository.write.ImportRecordWriteRepository
import com.moneymanager.domain.repository.write.MatchScopeWriteRepository
import com.moneymanager.domain.repository.write.ObservationWriteRepository
import com.moneymanager.domain.repository.write.PassThroughAccountWriteRepository
import com.moneymanager.domain.repository.write.PersonAccountOwnershipWriteRepository
import com.moneymanager.domain.repository.write.PersonAttributeWriteRepository
import com.moneymanager.domain.repository.write.PersonOverrideWriteRepository
import com.moneymanager.domain.repository.write.PersonWriteRepository
import com.moneymanager.domain.repository.write.ReconciliationLinkWriteRepository
import com.moneymanager.domain.repository.write.RelationshipTypeWriteRepository
import com.moneymanager.domain.repository.write.RelationshipWriteRepository
import com.moneymanager.domain.repository.write.ReportedBalanceWriteRepository
import com.moneymanager.domain.repository.write.SettingsWriteRepository
import com.moneymanager.domain.repository.write.TradeWriteRepository
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.domain.repository.write.TransferAttributeWriteRepository
import com.moneymanager.domain.repository.write.TransferSourceWriteRepository
import com.moneymanager.domain.strategy.StrategyLibrary
import com.moneymanager.importengineapi.EditGate
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importer.MatchSyncCheck
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides

/**
 * DI component for database-dependent dependencies.
 * Created after a database is opened, providing repositories and device information.
 *
 * Repository accessors expose the **write** interface (which extends the read interface), so test
 * setup and the read-facing groupings can both pull from here; the read-only [AuditReadRepository]
 * has no write variant. The app-facing [AppServices] ([toAppServices]) narrows the
 * entity repositories to their read interfaces so the UI cannot mutate them outside the ImportEngine.
 */
@DependencyGraph(DatabaseScope::class)
interface DatabaseComponent {
    val accountAttributeRepository: AccountAttributeWriteRepository
    val accountRepository: AccountWriteRepository
    val apiImportStrategyRepository: ApiImportStrategyWriteRepository
    val apiSessionRepository: ApiSessionWriteRepository
    val attributeTypeRepository: AttributeTypeWriteRepository
    val auditRepository: AuditReadRepository
    val categoryRepository: CategoryWriteRepository
    val accountMappingRepository: AccountMappingWriteRepository
    val csvImportRepository: CsvImportWriteRepository
    val csvImportStrategyRepository: CsvImportStrategyWriteRepository
    val csvStrategyExportService: CsvStrategyExportService
    val accountMappingExportService: AccountMappingExportService

    val assetExportService: AssetExportService
    val strategyLibrary: StrategyLibrary
    val currencyRepository: CurrencyWriteRepository

    val cryptoRepository: CryptoWriteRepository

    val tradeRepository: TradeWriteRepository
    val exchangeOrderRepository: ExchangeOrderWriteRepository
    val deviceRepository: DeviceWriteRepository
    val importDirectoryRepository: ImportDirectoryWriteRepository
    val importTimelineRepository: ImportTimelineReadRepository
    val reconciliationLinkRepository: ReconciliationLinkWriteRepository
    val reportedBalanceRepository: ReportedBalanceWriteRepository
    val importRecordRepository: ImportRecordWriteRepository
    val observationRepository: ObservationWriteRepository
    val matchScopeRepository: MatchScopeWriteRepository
    val personOverrideRepository: PersonOverrideWriteRepository
    val maintenanceService: DatabaseMaintenanceService
    val personAccountOwnershipRepository: PersonAccountOwnershipWriteRepository
    val personAttributeRepository: PersonAttributeWriteRepository
    val passThroughAccountRepository: PassThroughAccountWriteRepository
    val holidayCalendarRepository: HolidayCalendarWriteRepository
    val personRepository: PersonWriteRepository
    val relationshipTypeRepository: RelationshipTypeWriteRepository
    val settingsRepository: SettingsWriteRepository
    val transactionRepository: TransactionWriteRepository
    val transferAttributeRepository: TransferAttributeWriteRepository
    val relationshipRepository: RelationshipWriteRepository
    val transferSourceRepository: TransferSourceWriteRepository
    val deviceId: DeviceId
    val importEngine: ImportEngine

    @DependencyGraph.Factory
    interface Factory {
        fun create(
            @Provides database: MoneyManagerDatabaseWrapper,
            @Provides deviceId: DeviceId,
            @Provides editGate: EditGate,
            @Provides matchSyncCheck: MatchSyncCheck,
        ): DatabaseComponent
    }
}

/**
 * Builds the [DatabaseComponent] for an open [database], recording this device first: every write records
 * which device made it, so the graph takes the [DeviceId] as an input rather than querying for it while it
 * is built. Its one [ImportEngine] consults [editGate] before every write (a cloud-backed session locks it while
 * the cloud copy is ahead). [matchSyncCheck] makes every match sync prove itself against a whole-database one (tests only).
 */
suspend fun openDatabaseComponent(
    database: MoneyManagerDatabaseWrapper,
    editGate: EditGate = EditGate.AlwaysWritable,
    matchSyncCheck: MatchSyncCheck = MatchSyncCheck.OFF,
): DatabaseComponent {
    val deviceId = DeviceWriteRepositoryImpl(database, DeviceReadRepositoryImpl(database)).getOrCreateDevice(getDeviceInfo())
    return DatabaseComponent.create(database, deviceId, editGate, matchSyncCheck)
}
