package com.moneymanager.computername

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.posix.getenv

@OptIn(ExperimentalForeignApi::class)
internal actual fun hostName(): String? = getenv("COMPUTERNAME")?.toKString()
