package com.moneymanager.database.di

import com.moneymanager.database.repository.AuditReadRepositoryImpl
import com.moneymanager.database.repository.ExchangeOrderReadRepositoryImpl
import com.moneymanager.database.repository.MatchScopeReadRepositoryImpl
import com.moneymanager.database.repository.ObservationReadRepositoryImpl
import com.moneymanager.database.repository.ReconciliationReadRepositoryImpl
import com.moneymanager.database.repository.RelationshipReadRepositoryImpl
import com.moneymanager.database.repository.RelationshipTypeReadRepositoryImpl
import com.moneymanager.database.repository.ReportedBalanceReadRepositoryImpl
import com.moneymanager.database.repository.TradeReadRepositoryImpl
import com.moneymanager.database.repository.TransactionReadRepositoryImpl
import com.moneymanager.database.repository.TransferAttributeReadRepositoryImpl
import com.moneymanager.database.repository.TransferSourceReadRepositoryImpl
import com.moneymanager.database.repository.write.ExchangeOrderWriteRepositoryImpl
import com.moneymanager.database.repository.write.MatchScopeWriteRepositoryImpl
import com.moneymanager.database.repository.write.ObservationWriteRepositoryImpl
import com.moneymanager.database.repository.write.ReconciliationLinkWriteRepositoryImpl
import com.moneymanager.database.repository.write.RelationshipTypeWriteRepositoryImpl
import com.moneymanager.database.repository.write.RelationshipWriteRepositoryImpl
import com.moneymanager.database.repository.write.ReportedBalanceWriteRepositoryImpl
import com.moneymanager.database.repository.write.TradeWriteRepositoryImpl
import com.moneymanager.database.repository.write.TransactionWriteRepositoryImpl
import com.moneymanager.database.repository.write.TransferAttributeWriteRepositoryImpl
import com.moneymanager.database.repository.write.TransferSourceWriteRepositoryImpl
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.repository.AuditReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.ExchangeOrderReadRepository
import com.moneymanager.domain.repository.MatchScopeReadRepository
import com.moneymanager.domain.repository.ObservationReadRepository
import com.moneymanager.domain.repository.ReconciliationReadRepository
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.RelationshipTypeReadRepository
import com.moneymanager.domain.repository.ReportedBalanceReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.domain.repository.TransferAttributeReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.domain.repository.write.DeviceWriteRepository
import com.moneymanager.domain.repository.write.ExchangeOrderWriteRepository
import com.moneymanager.domain.repository.write.MatchScopeWriteRepository
import com.moneymanager.domain.repository.write.ObservationWriteRepository
import com.moneymanager.domain.repository.write.ReconciliationLinkWriteRepository
import com.moneymanager.domain.repository.write.RelationshipTypeWriteRepository
import com.moneymanager.domain.repository.write.RelationshipWriteRepository
import com.moneymanager.domain.repository.write.ReportedBalanceWriteRepository
import com.moneymanager.domain.repository.write.TradeWriteRepository
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.domain.repository.write.TransferAttributeWriteRepository
import com.moneymanager.domain.repository.write.TransferSourceWriteRepository
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(DatabaseScope::class)
@BindingContainer
object TransactionRepositories {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAuditRepository(database: MoneyManagerDatabaseWrapper): AuditReadRepository = AuditReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideReconciliationReadRepository(
        database: MoneyManagerDatabaseWrapper,
        csvImportStrategyRepository: CsvImportStrategyReadRepository,
    ): ReconciliationReadRepository = ReconciliationReadRepositoryImpl(database, csvImportStrategyRepository)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideReconciliationLinkWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: ReconciliationReadRepository,
    ): ReconciliationLinkWriteRepository = ReconciliationLinkWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideObservationReadRepository(database: MoneyManagerDatabaseWrapper): ObservationReadRepository =
        ObservationReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideObservationWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: ObservationReadRepository,
    ): ObservationWriteRepository = ObservationWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideMatchScopeReadRepository(database: MoneyManagerDatabaseWrapper): MatchScopeReadRepository =
        MatchScopeReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideMatchScopeWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: MatchScopeReadRepository,
    ): MatchScopeWriteRepository = MatchScopeWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTradeReadRepository(database: MoneyManagerDatabaseWrapper): TradeReadRepository = TradeReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTradeWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: TradeReadRepository,
    ): TradeWriteRepository = TradeWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideExchangeOrderReadRepository(database: MoneyManagerDatabaseWrapper): ExchangeOrderReadRepository =
        ExchangeOrderReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideExchangeOrderWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: ExchangeOrderReadRepository,
    ): ExchangeOrderWriteRepository = ExchangeOrderWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideReportedBalanceReadRepository(database: MoneyManagerDatabaseWrapper): ReportedBalanceReadRepository =
        ReportedBalanceReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideReportedBalanceWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: ReportedBalanceReadRepository,
    ): ReportedBalanceWriteRepository = ReportedBalanceWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideRelationshipTypeReadRepository(database: MoneyManagerDatabaseWrapper): RelationshipTypeReadRepository =
        RelationshipTypeReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideRelationshipTypeWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: RelationshipTypeReadRepository,
    ): RelationshipTypeWriteRepository = RelationshipTypeWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTransactionReadRepository(database: MoneyManagerDatabaseWrapper): TransactionReadRepository =
        TransactionReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTransactionWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: TransactionReadRepository,
    ): TransactionWriteRepository = TransactionWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTransferAttributeReadRepository(database: MoneyManagerDatabaseWrapper): TransferAttributeReadRepository =
        TransferAttributeReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTransferAttributeWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: TransferAttributeReadRepository,
    ): TransferAttributeWriteRepository = TransferAttributeWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideRelationshipReadRepository(database: MoneyManagerDatabaseWrapper): RelationshipReadRepository =
        RelationshipReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideRelationshipWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: RelationshipReadRepository,
    ): RelationshipWriteRepository = RelationshipWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTransferSourceReadRepository(database: MoneyManagerDatabaseWrapper): TransferSourceReadRepository =
        TransferSourceReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideTransferSourceWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceRepository: DeviceWriteRepository,
        reader: TransferSourceReadRepository,
    ): TransferSourceWriteRepository = TransferSourceWriteRepositoryImpl(database, deviceRepository, reader)
}
