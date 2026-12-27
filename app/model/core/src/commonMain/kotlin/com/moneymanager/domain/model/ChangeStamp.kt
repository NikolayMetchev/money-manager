package com.moneymanager.domain.model

import kotlin.time.Instant

/** One installation of the app: [installation] is the random value it is told from others by, and [name] is what people see. */
data class Device(
    val installation: String,
    val name: String,
)

/** What every change says of itself: when it was made, and on which device. */
data class ChangeStamp(
    val time: Instant,
    val device: Device,
)
