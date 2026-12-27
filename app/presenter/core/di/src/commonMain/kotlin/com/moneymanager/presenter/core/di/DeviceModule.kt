package com.moneymanager.presenter.core.di

import com.moneymanager.di.params.AppParams
import com.moneymanager.di.scope.AppScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.deviceName
import com.moneymanager.presenter.core.installation
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.todayIn

/** What this device remembers, and what it says of itself in every change. */
@ContributesTo(AppScope::class)
@BindingContainer
object DeviceModule {
    @Provides
    @SingleIn(AppScope::class)
    fun deviceMemory(params: AppParams): DeviceMemory = DeviceMemory(params.settings)

    @Provides
    fun device(
        params: AppParams,
        memory: DeviceMemory,
    ): Device = Device(memory.installation(), memory.deviceName(params.deviceName))

    @Provides
    fun changeStamp(
        params: AppParams,
        device: Device,
    ): ChangeStamp = ChangeStamp(params.clock.now(), device)

    @Provides
    fun today(params: AppParams): LocalDate = params.clock.todayIn(params.zone)
}
