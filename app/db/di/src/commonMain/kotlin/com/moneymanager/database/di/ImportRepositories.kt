package com.moneymanager.database.di

import com.moneymanager.database.repository.ApiImportStrategyReadRepositoryImpl
import com.moneymanager.database.repository.ApiSessionReadRepositoryImpl
import com.moneymanager.database.repository.CsvImportStrategyReadRepositoryImpl
import com.moneymanager.database.repository.ImportDirectoryReadRepositoryImpl
import com.moneymanager.database.repository.ImportRecordReadRepositoryImpl
import com.moneymanager.database.repository.ImportTimelineReadRepositoryImpl
import com.moneymanager.database.repository.write.ApiImportStrategyWriteRepositoryImpl
import com.moneymanager.database.repository.write.ApiSessionWriteRepositoryImpl
import com.moneymanager.database.repository.write.CsvImportReadRepositoryImpl
import com.moneymanager.database.repository.write.CsvImportStrategyWriteRepositoryImpl
import com.moneymanager.database.repository.write.CsvImportWriteRepositoryImpl
import com.moneymanager.database.repository.write.ImportDirectoryWriteRepositoryImpl
import com.moneymanager.database.repository.write.ImportRecordWriteRepositoryImpl
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.domain.repository.ApiSessionReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.ImportDirectoryReadRepository
import com.moneymanager.domain.repository.ImportRecordReadRepository
import com.moneymanager.domain.repository.ImportTimelineReadRepository
import com.moneymanager.domain.repository.write.ApiImportStrategyWriteRepository
import com.moneymanager.domain.repository.write.ApiSessionWriteRepository
import com.moneymanager.domain.repository.write.CsvImportStrategyWriteRepository
import com.moneymanager.domain.repository.write.CsvImportWriteRepository
import com.moneymanager.domain.repository.write.ImportDirectoryWriteRepository
import com.moneymanager.domain.repository.write.ImportRecordWriteRepository
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(DatabaseScope::class)
@BindingContainer
object ImportRepositories {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideApiImportStrategyReadRepository(database: MoneyManagerDatabaseWrapper): ApiImportStrategyReadRepository =
        ApiImportStrategyReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideApiImportStrategyWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: ApiImportStrategyReadRepository,
    ): ApiImportStrategyWriteRepository = ApiImportStrategyWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideApiSessionReadRepository(database: MoneyManagerDatabaseWrapper): ApiSessionReadRepository =
        ApiSessionReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideApiSessionWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: ApiSessionReadRepository,
    ): ApiSessionWriteRepository = ApiSessionWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCsvImportReadRepository(database: MoneyManagerDatabaseWrapper): CsvImportReadRepository =
        CsvImportReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCsvImportWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: CsvImportReadRepository,
    ): CsvImportWriteRepository = CsvImportWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCsvImportStrategyReadRepository(database: MoneyManagerDatabaseWrapper): CsvImportStrategyReadRepository =
        CsvImportStrategyReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCsvImportStrategyWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: CsvImportStrategyReadRepository,
    ): CsvImportStrategyWriteRepository = CsvImportStrategyWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideImportDirectoryReadRepository(database: MoneyManagerDatabaseWrapper): ImportDirectoryReadRepository =
        ImportDirectoryReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideImportDirectoryWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: ImportDirectoryReadRepository,
    ): ImportDirectoryWriteRepository = ImportDirectoryWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideImportRecordReadRepository(database: MoneyManagerDatabaseWrapper): ImportRecordReadRepository =
        ImportRecordReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideImportRecordWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: ImportRecordReadRepository,
    ): ImportRecordWriteRepository = ImportRecordWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideImportTimelineReadRepository(database: MoneyManagerDatabaseWrapper): ImportTimelineReadRepository =
        ImportTimelineReadRepositoryImpl(database)
}
