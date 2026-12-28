package com.moneymanager.ui.screens.strategy

import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.test.database.TEST_DEVICE
import kotlin.time.Clock

internal val TEST_STAMP = { ChangeStamp(Clock.System.now(), TEST_DEVICE) }
