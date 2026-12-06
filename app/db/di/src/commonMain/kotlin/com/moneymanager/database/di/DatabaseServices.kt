package com.moneymanager.database.di

import com.moneymanager.database.DatabaseMaintenanceService
import com.moneymanager.database.DatabaseMaintenanceServiceImpl
import com.moneymanager.database.repository.CryptoReadRepositoryImpl
import com.moneymanager.database.repository.CurrencyReadRepositoryImpl
import com.moneymanager.database.repository.HolidayCalendarReadRepositoryImpl
import com.moneymanager.database.repository.PassThroughAccountReadRepositoryImpl
import com.moneymanager.database.repository.SettingsReadRepositoryImpl
import com.moneymanager.database.repository.write.CryptoWriteRepositoryImpl
import com.moneymanager.database.repository.write.CurrencyWriteRepositoryImpl
import com.moneymanager.database.repository.write.HolidayCalendarWriteRepositoryImpl
import com.moneymanager.database.repository.write.PassThroughAccountWriteRepositoryImpl
import com.moneymanager.database.repository.write.SettingsWriteRepositoryImpl
import com.moneymanager.database.service.AccountMappingExportService
import com.moneymanager.database.service.ApiStrategyExportService
import com.moneymanager.database.service.AssetExportService
import com.moneymanager.database.service.CsvStrategyExportService
import com.moneymanager.database.service.StrategyLibraryService
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.HolidayCalendarReadRepository
import com.moneymanager.domain.repository.PassThroughAccountReadRepository
import com.moneymanager.domain.repository.SettingsReadRepository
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
import com.moneymanager.domain.strategy.StrategyLibrary
import com.moneymanager.importengineapi.EditGate
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importer.ImportEngineImpl
import com.moneymanager.importer.MatchSyncCheck
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(DatabaseScope::class)
@BindingContainer
object DatabaseServices {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideHolidayCalendarReadRepository(database: MoneyManagerDatabaseWrapper): HolidayCalendarReadRepository =
        HolidayCalendarReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideHolidayCalendarWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: HolidayCalendarReadRepository,
    ): HolidayCalendarWriteRepository = HolidayCalendarWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePassThroughAccountReadRepository(database: MoneyManagerDatabaseWrapper): PassThroughAccountReadRepository =
        PassThroughAccountReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePassThroughAccountWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: PassThroughAccountReadRepository,
    ): PassThroughAccountWriteRepository = PassThroughAccountWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCurrencyReadRepository(database: MoneyManagerDatabaseWrapper): CurrencyReadRepository = CurrencyReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCurrencyWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: CurrencyReadRepository,
    ): CurrencyWriteRepository = CurrencyWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCryptoReadRepository(database: MoneyManagerDatabaseWrapper): CryptoReadRepository = CryptoReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCryptoWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: CryptoReadRepository,
    ): CryptoWriteRepository = CryptoWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideSettingsReadRepository(database: MoneyManagerDatabaseWrapper): SettingsReadRepository = SettingsReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideSettingsWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: SettingsReadRepository,
    ): SettingsWriteRepository = SettingsWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideMaintenanceService(database: MoneyManagerDatabaseWrapper): DatabaseMaintenanceService =
        DatabaseMaintenanceServiceImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCsvStrategyExportService(
        accountRepository: AccountReadRepository,
        currencyRepository: CurrencyReadRepository,
        categoryRepository: CategoryReadRepository,
        accountMappingRepository: AccountMappingReadRepository,
        importEngine: ImportEngine,
    ): CsvStrategyExportService =
        CsvStrategyExportService(accountRepository, currencyRepository, categoryRepository, accountMappingRepository, importEngine)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAccountMappingExportService(
        accountRepository: AccountReadRepository,
        importEngine: ImportEngine,
    ): AccountMappingExportService = AccountMappingExportService(accountRepository, importEngine)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAssetExportService(
        currencyRepository: CurrencyReadRepository,
        cryptoRepository: CryptoReadRepository,
        importEngine: ImportEngine,
    ): AssetExportService = AssetExportService(currencyRepository, cryptoRepository, importEngine)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideApiStrategyExportService(): ApiStrategyExportService = ApiStrategyExportService()

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideStrategyLibrary(
        csvStrategyRepository: CsvImportStrategyReadRepository,
        apiStrategyRepository: ApiImportStrategyReadRepository,
        accountMappingRepository: AccountMappingReadRepository,
        passThroughAccountRepository: PassThroughAccountReadRepository,
        holidayCalendarRepository: HolidayCalendarReadRepository,
        csvStrategyExportService: CsvStrategyExportService,
        apiStrategyExportService: ApiStrategyExportService,
        accountMappingExportService: AccountMappingExportService,
        assetExportService: AssetExportService,
        importEngine: ImportEngine,
    ): StrategyLibrary =
        StrategyLibraryService(
            csvStrategyRepository,
            apiStrategyRepository,
            accountMappingRepository,
            passThroughAccountRepository,
            holidayCalendarRepository,
            csvStrategyExportService,
            apiStrategyExportService,
            accountMappingExportService,
            assetExportService,
            importEngine,
        )

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideImportEngine(
        transactionRepository: TransactionWriteRepository,
        accountRepository: AccountWriteRepository,
        accountAttributeRepository: AccountAttributeWriteRepository,
        personRepository: PersonWriteRepository,
        personAttributeRepository: PersonAttributeWriteRepository,
        ownershipRepository: PersonAccountOwnershipWriteRepository,
        categoryRepository: CategoryWriteRepository,
        currencyRepository: CurrencyWriteRepository,
        cryptoRepository: CryptoWriteRepository,
        tradeRepository: TradeWriteRepository,
        exchangeOrderRepository: ExchangeOrderWriteRepository,
        attributeTypeRepository: AttributeTypeWriteRepository,
        relationshipTypeRepository: RelationshipTypeWriteRepository,
        csvImportStrategyRepository: CsvImportStrategyWriteRepository,
        apiImportStrategyRepository: ApiImportStrategyWriteRepository,
        accountMappingRepository: AccountMappingWriteRepository,
        csvImportRepository: CsvImportWriteRepository,
        apiSessionRepository: ApiSessionWriteRepository,
        settingsRepository: SettingsWriteRepository,
        importDirectoryRepository: ImportDirectoryWriteRepository,
        passThroughAccountRepository: PassThroughAccountWriteRepository,
        holidayCalendarRepository: HolidayCalendarWriteRepository,
        relationshipRepository: RelationshipWriteRepository,
        reconciliationLinkRepository: ReconciliationLinkWriteRepository,
        observationRepository: ObservationWriteRepository,
        matchScopeRepository: MatchScopeWriteRepository,
        personOverrideRepository: PersonOverrideWriteRepository,
        importRecordRepository: ImportRecordWriteRepository,
        reportedBalanceRepository: ReportedBalanceWriteRepository,
        editGate: EditGate,
        matchSyncCheck: MatchSyncCheck,
    ): ImportEngine =
        ImportEngineImpl(
            transactionRepository = transactionRepository,
            accountRepository = accountRepository,
            accountAttributeRepository = accountAttributeRepository,
            personRepository = personRepository,
            personAttributeRepository = personAttributeRepository,
            ownershipRepository = ownershipRepository,
            categoryRepository = categoryRepository,
            currencyRepository = currencyRepository,
            cryptoRepository = cryptoRepository,
            tradeRepository = tradeRepository,
            exchangeOrderRepository = exchangeOrderRepository,
            attributeTypeRepository = attributeTypeRepository,
            relationshipTypeRepository = relationshipTypeRepository,
            csvImportStrategyRepository = csvImportStrategyRepository,
            apiImportStrategyRepository = apiImportStrategyRepository,
            accountMappingRepository = accountMappingRepository,
            csvImportRepository = csvImportRepository,
            apiSessionRepository = apiSessionRepository,
            settingsRepository = settingsRepository,
            importDirectoryRepository = importDirectoryRepository,
            passThroughAccountRepository = passThroughAccountRepository,
            holidayCalendarRepository = holidayCalendarRepository,
            relationshipRepository = relationshipRepository,
            reconciliationLinkRepository = reconciliationLinkRepository,
            observationRepository = observationRepository,
            matchScopeRepository = matchScopeRepository,
            personOverrideRepository = personOverrideRepository,
            importRecordRepository = importRecordRepository,
            reportedBalanceRepository = reportedBalanceRepository,
            editGate = editGate,
            matchSyncCheck = matchSyncCheck,
        )
}
