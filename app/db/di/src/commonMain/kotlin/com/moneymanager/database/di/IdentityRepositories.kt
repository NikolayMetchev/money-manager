package com.moneymanager.database.di

import com.moneymanager.database.repository.AccountAttributeReadRepositoryImpl
import com.moneymanager.database.repository.AccountMappingReadRepositoryImpl
import com.moneymanager.database.repository.AccountReadRepositoryImpl
import com.moneymanager.database.repository.AttributeTypeReadRepositoryImpl
import com.moneymanager.database.repository.CategoryReadRepositoryImpl
import com.moneymanager.database.repository.DeviceReadRepositoryImpl
import com.moneymanager.database.repository.PersonAccountOwnershipReadRepositoryImpl
import com.moneymanager.database.repository.PersonAttributeReadRepositoryImpl
import com.moneymanager.database.repository.PersonOverrideReadRepositoryImpl
import com.moneymanager.database.repository.PersonReadRepositoryImpl
import com.moneymanager.database.repository.write.AccountAttributeWriteRepositoryImpl
import com.moneymanager.database.repository.write.AccountMappingWriteRepositoryImpl
import com.moneymanager.database.repository.write.AccountWriteRepositoryImpl
import com.moneymanager.database.repository.write.AttributeTypeWriteRepositoryImpl
import com.moneymanager.database.repository.write.CategoryWriteRepositoryImpl
import com.moneymanager.database.repository.write.DeviceWriteRepositoryImpl
import com.moneymanager.database.repository.write.PersonAccountOwnershipWriteRepositoryImpl
import com.moneymanager.database.repository.write.PersonAttributeWriteRepositoryImpl
import com.moneymanager.database.repository.write.PersonOverrideWriteRepositoryImpl
import com.moneymanager.database.repository.write.PersonWriteRepositoryImpl
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.repository.AccountAttributeReadRepository
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.DeviceReadRepository
import com.moneymanager.domain.repository.PersonAccountOwnershipReadRepository
import com.moneymanager.domain.repository.PersonAttributeReadRepository
import com.moneymanager.domain.repository.PersonOverrideReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.write.AccountAttributeWriteRepository
import com.moneymanager.domain.repository.write.AccountMappingWriteRepository
import com.moneymanager.domain.repository.write.AccountWriteRepository
import com.moneymanager.domain.repository.write.AttributeTypeWriteRepository
import com.moneymanager.domain.repository.write.CategoryWriteRepository
import com.moneymanager.domain.repository.write.DeviceWriteRepository
import com.moneymanager.domain.repository.write.PersonAccountOwnershipWriteRepository
import com.moneymanager.domain.repository.write.PersonAttributeWriteRepository
import com.moneymanager.domain.repository.write.PersonOverrideWriteRepository
import com.moneymanager.domain.repository.write.PersonWriteRepository
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(DatabaseScope::class)
@BindingContainer
object IdentityRepositories {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAccountAttributeReadRepository(database: MoneyManagerDatabaseWrapper): AccountAttributeReadRepository =
        AccountAttributeReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAccountAttributeWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: AccountAttributeReadRepository,
    ): AccountAttributeWriteRepository = AccountAttributeWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAccountReadRepository(database: MoneyManagerDatabaseWrapper): AccountReadRepository = AccountReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAccountWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: AccountReadRepository,
    ): AccountWriteRepository = AccountWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAttributeTypeReadRepository(database: MoneyManagerDatabaseWrapper): AttributeTypeReadRepository =
        AttributeTypeReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAttributeTypeWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: AttributeTypeReadRepository,
    ): AttributeTypeWriteRepository = AttributeTypeWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCategoryReadRepository(database: MoneyManagerDatabaseWrapper): CategoryReadRepository = CategoryReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideCategoryWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: CategoryReadRepository,
    ): CategoryWriteRepository = CategoryWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAccountMappingReadRepository(database: MoneyManagerDatabaseWrapper): AccountMappingReadRepository =
        AccountMappingReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideAccountMappingWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: AccountMappingReadRepository,
    ): AccountMappingWriteRepository = AccountMappingWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonOverrideReadRepository(database: MoneyManagerDatabaseWrapper): PersonOverrideReadRepository =
        PersonOverrideReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonOverrideWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: PersonOverrideReadRepository,
    ): PersonOverrideWriteRepository = PersonOverrideWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideDeviceReadRepository(database: MoneyManagerDatabaseWrapper): DeviceReadRepository = DeviceReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun provideDeviceWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: DeviceReadRepository,
    ): DeviceWriteRepository = DeviceWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonAttributeReadRepository(database: MoneyManagerDatabaseWrapper): PersonAttributeReadRepository =
        PersonAttributeReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonAttributeWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        reader: PersonAttributeReadRepository,
    ): PersonAttributeWriteRepository = PersonAttributeWriteRepositoryImpl(database, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonReadRepository(database: MoneyManagerDatabaseWrapper): PersonReadRepository = PersonReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: PersonReadRepository,
    ): PersonWriteRepository = PersonWriteRepositoryImpl(database, deviceId, reader)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonAccountOwnershipReadRepository(database: MoneyManagerDatabaseWrapper): PersonAccountOwnershipReadRepository =
        PersonAccountOwnershipReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun providePersonAccountOwnershipWriteRepository(
        database: MoneyManagerDatabaseWrapper,
        deviceId: DeviceId,
        reader: PersonAccountOwnershipReadRepository,
    ): PersonAccountOwnershipWriteRepository = PersonAccountOwnershipWriteRepositoryImpl(database, deviceId, reader)
}
