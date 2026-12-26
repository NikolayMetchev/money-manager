package com.moneymanager.screens.strategy

import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.test.core.db.TEST_DEVICE
import kotlin.time.Clock

internal val TEST_STAMP = { ChangeStamp(Clock.System.now(), TEST_DEVICE) }
